package app.ultraviolet.downloads

import android.content.Context
import android.net.Uri
import android.widget.Toast
import androidx.annotation.StringRes
import androidx.core.net.toUri
import androidx.hilt.work.HiltWorker
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import app.ultraviolet.R
import app.ultraviolet.debug.DebugLog
import app.ultraviolet.di.AppScope
import app.ultraviolet.settings.DataSaver
import app.ultraviolet.twitch.await
import app.ultraviolet.twitch.catching
import app.ultraviolet.twitch.playback.ClipPlayback
import app.ultraviolet.twitch.playback.VideoPlaybackException
import app.ultraviolet.twitch.playback.VideoPlaybackResolver
import app.ultraviolet.twitch.publicapi.ViewerGql
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.io.OutputStream
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

/** How far a clip is on its way to the phone. */
sealed interface ClipSave {
    /** Not on the phone (or not any more). */
    data object None : ClipSave
    /** Waits for a network (Wi-Fi with the data saver), or for its next try. */
    data object Waiting : ClipSave
    /** [percent]: null until its size is known. */
    data class Saving(val percent: Int?) : ClipSave
    data class Saved(val uri: Uri) : ClipSave
}

/** The clip to save, with what is known about it; without a [title] both names are looked up. */
data class ClipToSave(
    val id: String,
    val channel: String,
    val title: String,
    /** Made just now: Twitch needs a moment before it has the clip's files. */
    val justMade: Boolean = false,
)

/**
 * Clips saved as videos in the phone's gallery ([ClipFiles]), in the best quality, by [ClipSaveWorker]: it goes on when
 * the app is left. Unlike [VideoDownloads] these are ordinary files that belong to the user.
 */
@Singleton
class ClipSaves @Inject constructor(
    @ApplicationContext private val context: Context,
    private val files: ClipFiles,
    private val dataSaver: DataSaver,
    @AppScope private val scope: CoroutineScope,
) {
    private val work get() = WorkManager.getInstance(context)

    /** Starts saving [clip]; nothing when that is already going on. */
    fun save(clip: ClipToSave) {
        scope.launch { work.enqueueUniqueWork(workName(clip.id), ExistingWorkPolicy.KEEP, ClipSaveWorker.request(clip, dataSaver.holdsDownloads.first())) }
    }

    fun cancel(id: String) {
        work.cancelUniqueWork(workName(id))
    }

    /** How far clip [id] is. A saved one is looked for in the gallery each time this is collected. */
    fun state(id: String): Flow<ClipSave> = work.getWorkInfosForUniqueWorkFlow(workName(id)).map { infos ->
        val info = infos.firstOrNull() ?: return@map ClipSave.None
        when (info.state) {
            WorkInfo.State.ENQUEUED, WorkInfo.State.BLOCKED -> ClipSave.Waiting
            WorkInfo.State.RUNNING -> ClipSave.Saving(info.progress.getInt(ClipSaveWorker.PERCENT, -1).takeIf { it >= 0 })
            WorkInfo.State.SUCCEEDED ->
                info.outputData.getString(ClipSaveWorker.URI)?.toUri()?.takeIf { files.exists(it) }?.let { ClipSave.Saved(it) } ?: ClipSave.None
            WorkInfo.State.FAILED, WorkInfo.State.CANCELLED -> ClipSave.None
        }
    }.distinctUntilChanged()

    private fun workName(id: String) = "save_clip:$id"
}

/** Saves one clip: finds its files, copies the best one to the gallery, and says how it went. */
@HiltWorker
class ClipSaveWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted params: WorkerParameters,
    private val http: OkHttpClient,
    private val resolver: VideoPlaybackResolver,
    private val gql: ViewerGql,
    private val files: ClipFiles,
) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val id = inputData.getString(ID) ?: return Result.failure()
        return try {
            val best = find(id).qualities.first()
            val uri = files.write(name(id)) { copy(best.url, it) }
            DebugLog.log("clip", "Clip saved (${best.label})")
            say(R.string.clip_save_done)
            Result.success(workDataOf(URI to uri.toString()))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // The class only: the message can carry an address.
            DebugLog.warn("clip", "Clip not saved: ${e.javaClass.simpleName}")
            val message = when (e) {
                is VideoPlaybackException.NotFound -> R.string.clip_save_gone
                is ClipFiles.NotWritten -> R.string.clip_save_not_written
                else -> if (e is IOException && runAttemptCount < RETRIES) return Result.retry() else R.string.clip_save_failed
            }
            say(message)
            Result.failure()
        }
    }

    /** The clip's files; one [ClipToSave.justMade] is asked for again until Twitch has them. */
    private suspend fun find(id: String): ClipPlayback {
        if (inputData.getBoolean(JUST_MADE, false)) {
            repeat(JUST_MADE_TRIES) {
                try {
                    return resolver.clip(id)
                } catch (e: VideoPlaybackException.NotFound) {
                    delay(JUST_MADE_WAIT_MS)
                }
            }
        }
        return resolver.clip(id)
    }

    private suspend fun name(id: String): String {
        val channel = inputData.getString(CHANNEL).orEmpty()
        val title = inputData.getString(TITLE).orEmpty()
        if (title.isNotBlank()) return ClipFiles.nameOf(channel, title, id)
        val found = catching { gql.videoDetails(id, clip = true) }.getOrNull()
        return ClipFiles.nameOf(found?.displayName ?: channel, found?.title.orEmpty(), id)
    }

    private suspend fun copy(url: String, out: OutputStream) = withContext(Dispatchers.IO) {
        http.newCall(Request.Builder().url(url).build()).await().use { answer ->
            if (!answer.isSuccessful) throw IOException("Clip file ${answer.code}")
            val size = answer.body.contentLength()
            val input = answer.body.byteStream()
            val buffer = ByteArray(64 * 1024)
            var copied = 0L
            var told = -1
            while (true) {
                currentCoroutineContext().ensureActive()
                val read = input.read(buffer)
                if (read < 0) break
                try {
                    out.write(buffer, 0, read)
                } catch (e: IOException) {
                    throw ClipFiles.NotWritten(e)
                }
                copied += read
                val percent = if (size > 0) (copied * 100 / size).toInt() else -1
                if (percent >= told + PERCENT_STEP) {
                    told = percent
                    setProgress(workDataOf(PERCENT to percent))
                }
            }
            if (copied == 0L || size >= 0 && copied != size) throw IOException("Clip file cut off")
        }
    }

    private suspend fun say(@StringRes text: Int) = withContext(Dispatchers.Main) {
        Toast.makeText(applicationContext, text, Toast.LENGTH_LONG).show()
    }

    companion object {
        internal const val URI = "uri"
        internal const val PERCENT = "percent"
        private const val ID = "id"
        private const val CHANNEL = "channel"
        private const val TITLE = "title"
        private const val JUST_MADE = "just_made"
        /** Each step is written to WorkManager's database. */
        private const val PERCENT_STEP = 5
        private const val RETRIES = 3
        private const val JUST_MADE_TRIES = 12
        private const val JUST_MADE_WAIT_MS = 5_000L

        internal fun request(clip: ClipToSave, wifiOnly: Boolean) = OneTimeWorkRequestBuilder<ClipSaveWorker>()
            .setConstraints(Constraints.Builder().setRequiredNetworkType(if (wifiOnly) NetworkType.UNMETERED else NetworkType.CONNECTED).build())
            .setBackoffCriteria(BackoffPolicy.LINEAR, 10, TimeUnit.SECONDS)
            .setInputData(
                Data.Builder().putString(ID, clip.id).putString(CHANNEL, clip.channel).putString(TITLE, clip.title)
                    .putBoolean(JUST_MADE, clip.justMade).build(),
            )
            .build()
    }
}
