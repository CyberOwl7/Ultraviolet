package app.ultraviolet.downloads

import android.content.Context
import androidx.annotation.OptIn
import androidx.hilt.work.HiltWorker
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.scheduler.Requirements
import androidx.media3.exoplayer.scheduler.Scheduler
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import app.ultraviolet.background.appOnScreen
import app.ultraviolet.debug.DebugLog
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/**
 * Goes on with downloads that waited for a network, once it is there and the app is closed. Android 12 and newer
 * refuse to start [VideoDownloadService] from the background (Media3's own scheduler would crash the app there), so the
 * downloads run in this job, ten minutes at a time as Android allows, until they are done or the app is opened.
 */
@OptIn(UnstableApi::class)
@HiltWorker
class DownloadResumeWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted params: WorkerParameters,
    private val downloads: VideoDownloads,
) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = withContext(Dispatchers.Main) {
        if (VideoDownloadService.running || !downloads.unfinished()) return@withContext Result.success()
        DebugLog.log("downloads", "Going on with downloads in the background")
        val manager = downloads.manager
        running = true
        manager.resumeDownloads()
        try {
            while (downloads.unfinished()) {
                // The network went, or is one the data saver keeps downloads off: this job waits for the next.
                if (manager.isInitialized && manager.isWaitingForRequirements) {
                    schedule(applicationContext, manager.requirements, ExistingWorkPolicy.APPEND_OR_REPLACE)
                    break
                }
                delay(CHECK_MS)
            }
        } finally {
            running = false
            // Out of time (the job comes again): the process may be frozen now, which would fail what is loading.
            if (!VideoDownloadService.running && !appOnScreen()) manager.pauseDownloads()
        }
        Result.success()
    }

    companion object {
        private const val WORK = "resume_downloads"
        private const val CHECK_MS = 5_000L

        /** The job is loading downloads: planning it anew would stop it, and it does so itself when the network goes. Main thread. */
        internal var running = false
            private set

        /** Once a network that meets [requirements] is there. */
        fun schedule(context: Context, requirements: Requirements, policy: ExistingWorkPolicy = ExistingWorkPolicy.KEEP) {
            val network = if (requirements.isUnmeteredNetworkRequired) NetworkType.UNMETERED else NetworkType.CONNECTED
            val request = OneTimeWorkRequestBuilder<DownloadResumeWorker>()
                .setConstraints(Constraints.Builder().setRequiredNetworkType(network).build())
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork(WORK, policy, request)
        }
    }
}

/** What Media3's download service asks to be started again with, when it stops because the network went. */
@OptIn(UnstableApi::class)
internal class DownloadResumeScheduler(private val context: Context) : Scheduler {
    override fun schedule(requirements: Requirements, servicePackage: String, serviceAction: String): Boolean {
        // Replaced, not kept: Wi-Fi may be asked for now where any network would do before.
        DownloadResumeWorker.schedule(context, requirements, ExistingWorkPolicy.REPLACE)
        return true
    }

    /** Left to run: it ends by itself when nothing is to be done, and may be what is downloading right now. */
    override fun cancel(): Boolean = true

    override fun getSupportedRequirements(requirements: Requirements): Requirements =
        requirements.filterRequirements(Requirements.NETWORK or Requirements.NETWORK_UNMETERED)
}
