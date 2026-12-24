package app.ultraviolet.playback

import android.content.Context
import android.net.ConnectivityManager
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.TransferListener
import app.ultraviolet.debug.DebugLog
import app.ultraviolet.di.AppScope
import app.ultraviolet.settings.SettingsStore
import app.ultraviolet.twitch.playback.MutedPart
import app.ultraviolet.twitch.playback.MutedSound
import app.ultraviolet.twitch.playback.PartSound
import app.ultraviolet.twitch.playback.SoundSource
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn
import okhttp3.Headers.Companion.toHeaders
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InterruptedIOException
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Brings back the sound of the parts of past videos that Twitch muted, where Twitch still has it (Settings › Playback):
 * see [MutedPart] and docs/muted-videos.md. For the video player and for videos being saved on the phone.
 */
@OptIn(UnstableApi::class)
@Singleton
class RestoredSound @Inject constructor(
    @ApplicationContext context: Context,
    private val http: OkHttpClient,
    settings: SettingsStore,
    @AppScope scope: CoroutineScope,
) {
    private val known = MutedSound()
    private val on = settings.restoreMutedSound.stateIn(scope, SharingStarted.Eagerly, true)
    private val connectivity = context.getSystemService(ConnectivityManager::class.java)

    /** Whether [part] was loaded without sound. */
    fun isSilent(part: MutedPart): Boolean = known.isSilent(part)

    /**
     * [upstream], with the sound of muted parts in it. [patienceMs]: how long the sound may take to come from another
     * quality's file.
     */
    fun factory(upstream: DataSource.Factory, patienceMs: Long): DataSource.Factory {
        val files = http.newBuilder().callTimeout(patienceMs, TimeUnit.MILLISECONDS).build()
        return DataSource.Factory {
            MutedSoundDataSource(upstream.createDataSource(), files, known, on = { on.value }, large = { connectivity?.isActiveNetworkMetered == false })
        }
    }

    companion object {
        /** A part lasts 10 s, and its picture has to come in that time too. */
        const val PLAYING_MS = 6_000L
        const val SAVING_MS = 60_000L
    }
}

/** Hands on what [upstream] loads; a muted part of a past video with its sound, when one of the [SoundSource]s has it. */
@UnstableApi
class MutedSoundDataSource(
    private val upstream: DataSource,
    private val files: OkHttpClient,
    private val known: MutedSound,
    private val on: () -> Boolean,
    /** Whether files of several megabytes may be loaded for a part's sound. */
    private val large: () -> Boolean,
) : DataSource {
    private class Swapping(val part: MutedPart, val source: SoundSource, sound: PartSound, var skip: Long, var left: Long) {
        val swap = PartSound.swap(part.extension, sound)
        val input = ByteArray(CHUNK)
        /** What is ready to be read, from [at] on. */
        val output = Output()
        var at = 0
        var ended = false
    }

    /** Without the copy that reading a ByteArrayOutputStream makes. */
    private class Output : ByteArrayOutputStream(2 * CHUNK) {
        fun copyTo(buffer: ByteArray, offset: Int, from: Int, length: Int) = System.arraycopy(buf, from, buffer, offset, length)
    }

    private var swapping: Swapping? = null
    private var nothingLeft = false

    override fun addTransferListener(transferListener: TransferListener) = upstream.addTransferListener(transferListener)

    override fun open(dataSpec: DataSpec): Long {
        swapping = null
        nothingLeft = false
        val part = MutedPart.of(dataSpec.uri.toString()) ?: return upstream.open(dataSpec)
        if (on()) {
            for (source in known.sources(part, large(), resumed = dataSpec.position > 0)) {
                if (source.quality == null) {
                    return openOriginal(dataSpec, part, source) ?: continue
                }
                val sound = try {
                    soundOf(part, source) ?: continue
                } catch (e: IOException) {
                    // The player doesn't want this part any more.
                    if (Thread.currentThread().isInterrupted) throw e
                    // Too slow, or no answer. Another one would take as long again, and the picture is waiting.
                    if (source.large) known.tooSlow(part)
                    break
                }
                upstream.open(dataSpec.buildUpon().setUri(part.silent).setPosition(0).setLength(C.LENGTH_UNSET.toLong()).build())
                swapping = Swapping(part, source, sound, skip = dataSpec.position, left = dataSpec.length)
                return dataSpec.length
            }
            DebugLog.log("video", "Muted part ${part.number}: no sound for it")
        }
        known.plays(part, null)
        return openSilent(dataSpec, part)
    }

    private fun openSilent(dataSpec: DataSpec, part: MutedPart): Long = try {
        upstream.open(dataSpec.buildUpon().setUri(part.silent).build())
    } catch (e: HttpDataSource.InvalidResponseCodeException) {
        // The rest of a part whose beginning was saved from its original: the file with silence may be shorter than that.
        if (e.responseCode != 416 || dataSpec.position == 0L) throw e
        upstream.close()
        nothingLeft = true
        0
    }

    /** Null when Twitch doesn't have it. No answer at all is the network's fault: the player asks again by itself. */
    private fun openOriginal(dataSpec: DataSpec, part: MutedPart, source: SoundSource): Long? = try {
        val spec = dataSpec.buildUpon().setUri(part.url(source))
            // The flag keeps Media3 from adding an Accept-Encoding of its own. (Videos aren't compressed, whatever is asked.)
            .setHttpRequestHeaders(dataSpec.httpRequestHeaders + source.asked.headers).setFlags(dataSpec.flags or DataSpec.FLAG_ALLOW_GZIP)
            .build()
        upstream.open(spec).also { plays(part, source) }
    } catch (e: HttpDataSource.InvalidResponseCodeException) {
        upstream.close()
        if (e.responseCode in GONE) known.gone(part, source)
        null
    }

    /** The sound in the file of another quality; null when Twitch doesn't have it. */
    private fun soundOf(part: MutedPart, source: SoundSource): PartSound? =
        files.newCall(Request.Builder().url(part.url(source)).headers(source.asked.headers.toHeaders()).build()).execute().use { response ->
            if (response.code in GONE) known.gone(part, source)
            if (!response.isSuccessful) return null
            val reader = PartSound.reader(part.extension)
            val bytes = ByteArray(CHUNK)
            val body = response.body.byteStream()
            while (true) {
                val n = body.read(bytes)
                if (n < 0) break
                if (Thread.currentThread().isInterrupted) throw InterruptedIOException()
                reader.add(bytes, n)
            }
            reader.sound() ?: null.also { known.gone(part, source) }
        }

    private fun plays(part: MutedPart, source: SoundSource) {
        known.plays(part, source)
        DebugLog.log("video", "Muted part ${part.number}: sound from $source")
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        val s = swapping ?: return if (nothingLeft) C.RESULT_END_OF_INPUT else upstream.read(buffer, offset, length)
        if (length == 0) return 0
        while (true) {
            val ready = s.output.size() - s.at
            when {
                s.left == 0L || (ready == 0 && s.ended) -> return C.RESULT_END_OF_INPUT
                ready == 0 -> fill(s)
                s.skip > 0 -> minOf(s.skip, ready.toLong()).let { s.skip -= it; s.at += it.toInt() }
                else -> {
                    val n = minOf(length, ready).let { if (s.left > 0) minOf(it.toLong(), s.left).toInt() else it }
                    s.output.copyTo(buffer, offset, s.at, n)
                    s.at += n
                    if (s.left > 0) s.left -= n
                    return n
                }
            }
        }
    }

    private fun fill(s: Swapping) {
        s.output.reset()
        s.at = 0
        val n = upstream.read(s.input, 0, s.input.size)
        val undecided = s.swap.fits == null
        if (n == C.RESULT_END_OF_INPUT) {
            s.ended = true
            s.swap.finish(s.output)
        } else {
            s.swap.add(s.input, n, s.output)
        }
        when {
            !undecided || (s.swap.fits == null && !s.ended) -> Unit
            s.swap.fits == true -> plays(s.part, s.source)
            else -> {
                known.gone(s.part, s.source)
                known.plays(s.part, null)
                DebugLog.log("video", "Muted part ${s.part.number}: the sound from ${s.source} doesn't go with it")
            }
        }
    }

    override fun getUri(): Uri? = upstream.uri

    override fun getResponseHeaders(): Map<String, List<String>> = upstream.responseHeaders

    override fun close() {
        swapping = null
        nothingLeft = false
        upstream.close()
    }

    private companion object {
        const val CHUNK = 64 * 1024
        /** What Twitch's servers say of a file that isn't there. */
        val GONE = setOf(403, 404, 410)
    }
}
