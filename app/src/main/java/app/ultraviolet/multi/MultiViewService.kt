package app.ultraviolet.multi

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import app.ultraviolet.MainActivity
import app.ultraviolet.R
import app.ultraviolet.debug.DebugLog
import app.ultraviolet.language.AppLanguage
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * Keeps the app in the foreground (media playback) while the multi-view's streams play, so they go on when the app
 * is left or the screen turns off: without it Android may stop the process (or its network) within minutes. Its
 * notification names the streams heard, brings the app back, and has Stop ([MultiViewStopReceiver]).
 *
 * The players stay in the multi-view's view model; this only holds the process. It is started while the multi-view
 * is on screen (Android 12+ doesn't let an app start one from the background) and stopped once nothing is to play.
 */
@AndroidEntryPoint
class MultiViewService : Service() {
    @Inject lateinit var store: MultiStreams

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var follow: Job? = null

    override fun attachBaseContext(newBase: Context) = super.attachBaseContext(AppLanguage.wrap(newBase))

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // Foreground first: Android wants it within seconds of the start, also when the service ends right away.
        val type = if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK else 0
        val started = runCatching { ServiceCompat.startForeground(this, NOTIFICATION_ID, notification(this, MultiViewSetup()), type) }
        // A stop asked for while this start was on its way (see stop()) ends the service here, now that it may.
        val stopNow = stopWhenStarted
        starting = false
        stopWhenStarted = false
        if (started.isFailure || stopNow || !store.playing.value) {
            started.exceptionOrNull()?.let { DebugLog.warn("multi", "Multi-view: no background playback (${it.javaClass.simpleName})") }
            stopSelf()
            return START_NOT_STICKY
        }
        follow?.cancel()
        follow = scope.launch {
            // Only what the notification shows: a layout or ear change doesn't rebuild and repost it.
            store.setup.map { MultiViewSetup(logins = it.logins, audio = it.audio, alsoHeard = it.alsoHeard) }.distinctUntilChanged().collect { s ->
                val allowed = app.ultraviolet.notify.canPostNotifications(this@MultiViewService)
                if (!allowed) return@collect
                @Suppress("MissingPermission") // asked just above
                runCatching { NotificationManagerCompat.from(this@MultiViewService).notify(NOTIFICATION_ID, notification(this@MultiViewService, s)) }
            }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL_ID = "multi_view"
        /** Its own number: one shared with another foreground service (the streak save has 7178) would replace that one's notification. */
        private const val NOTIFICATION_ID = 7180

        /**
         * A start is on its way and the service hasn't gone into the foreground for it yet (onStartCommand). Android
         * closes the app when a service started with startForegroundService() is stopped before that, so a [stop]
         * in that moment is left to onStartCommand ([stopWhenStarted]). Main thread, like [start] and [stop].
         */
        private var starting = false
        private var stopWhenStarted = false

        fun start(context: Context) {
            starting = true
            stopWhenStarted = false
            runCatching { ContextCompat.startForegroundService(context, Intent(context, MultiViewService::class.java)) }
                .onFailure {
                    starting = false
                    DebugLog.warn("multi", "Multi-view: background playback didn't start (${it.javaClass.simpleName})")
                }
        }

        fun stop(context: Context) {
            if (starting) {
                stopWhenStarted = true
                return
            }
            context.stopService(Intent(context, MultiViewService::class.java))
        }

        private fun notification(context: Context, s: MultiViewSetup): Notification {
            context.getSystemService(NotificationManager::class.java).createNotificationChannel(
                NotificationChannel(CHANNEL_ID, context.getString(R.string.multi_notify_channel), NotificationManager.IMPORTANCE_LOW),
            )
            val open = PendingIntent.getActivity(
                context, 0,
                Intent(context, MainActivity::class.java).setAction(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            val stop = PendingIntent.getBroadcast(
                context, 0,
                Intent(context, MultiViewStopReceiver::class.java),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            val heard = s.logins.filter { it in s.heard }
            val text = when {
                s.logins.isEmpty() -> null
                heard.isEmpty() -> context.getString(R.string.multi_notify_muted)
                else -> context.getString(R.string.multi_notify_hearing, heard.joinToString(", "))
            }
            return NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_notification)
                .setContentTitle(context.getString(R.string.multi_notify_title))
                .setContentText(text)
                .setContentIntent(open)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setSilent(true)
                .setCategory(NotificationCompat.CATEGORY_TRANSPORT)
                .addAction(0, context.getString(R.string.multi_notify_stop), stop)
                .build()
        }
    }
}

/** The multi-view notification's Stop: the streams stop until the multi-view is on screen again. */
@AndroidEntryPoint
class MultiViewStopReceiver : BroadcastReceiver() {
    @Inject lateinit var store: MultiStreams

    override fun onReceive(context: Context, intent: Intent) {
        store.stopRequests.tryEmit(Unit)
        MultiViewService.stop(context)
    }
}
