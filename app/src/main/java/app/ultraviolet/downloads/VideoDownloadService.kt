package app.ultraviolet.downloads

import android.app.Notification
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.offline.Download
import androidx.media3.exoplayer.offline.DownloadManager
import androidx.media3.exoplayer.offline.DownloadNotificationHelper
import androidx.media3.exoplayer.offline.DownloadService
import androidx.media3.exoplayer.scheduler.PlatformScheduler
import androidx.media3.exoplayer.scheduler.Scheduler
import app.ultraviolet.MainActivity
import app.ultraviolet.R
import app.ultraviolet.language.AppLanguage
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject

/** Runs [VideoDownloads] with a progress notification (Media3's DownloadService, foreground type dataSync). */
@OptIn(UnstableApi::class)
@AndroidEntryPoint
class VideoDownloadService : DownloadService(
    NOTIFICATION_ID,
    DEFAULT_FOREGROUND_NOTIFICATION_UPDATE_INTERVAL,
    CHANNEL_ID,
    R.string.downloads_channel,
    0,
) {
    @Inject lateinit var downloads: VideoDownloads

    private val notifications by lazy { DownloadNotificationHelper(this, CHANNEL_ID) }

    override fun attachBaseContext(newBase: Context) = super.attachBaseContext(AppLanguage.wrap(newBase))

    override fun getDownloadManager(): DownloadManager = downloads.manager

    override fun getScheduler(): Scheduler = PlatformScheduler(this, JOB_ID)

    override fun getForegroundNotification(downloads: MutableList<Download>, notMetRequirements: Int): Notification {
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        return notifications.buildProgressNotification(this, R.drawable.ic_notification, open, null, downloads, notMetRequirements)
    }

    private companion object {
        const val NOTIFICATION_ID = 4_201
        const val JOB_ID = 4_202
        const val CHANNEL_ID = "downloads"
    }
}
