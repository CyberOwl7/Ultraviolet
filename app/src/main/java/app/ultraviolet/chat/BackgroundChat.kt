package app.ultraviolet.chat

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.text.format.DateFormat
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import app.ultraviolet.MainActivity
import app.ultraviolet.R
import app.ultraviolet.debug.DebugLog
import app.ultraviolet.di.AppScope
import app.ultraviolet.language.AppLanguage
import dagger.hilt.android.AndroidEntryPoint
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.util.Date
import javax.inject.Inject
import javax.inject.Singleton

/** Keeps the app process running while chat is open in the background (a foreground service), or lets it go. */
interface ChatKeepAlive {
    /**
     * [untilMs]: wall-clock time the chat will be let go, for the notification; null = until the user returns.
     * [pip]: the app went into a picture-in-picture window, where chat stays connected for as long as it's open.
     */
    fun start(untilMs: Long?, pip: Boolean = false)
    /** The running keep-alive's notification now says [untilMs] (as in [start]): the PiP window closed. */
    fun update(untilMs: Long?)
    fun stop()
}

/**
 * How long open chats stay connected once the app is out of sight (Settings › Chat › "Keep chat connected in the
 * background": [BackgroundChatPolicy.DEFAULT_MINUTES] by default, a choice of times, or always). Without this,
 * Android freezes a backgrounded app that plays nothing within seconds, and the chat connection dies with it.
 *
 * - [leaving] (Activity.onPause, while still visible, the only time Android lets it start): with a chat open, the
 *   keep-alive service starts. Into PiP, the app stays visible (no [hidden]), so chat stays connected for as long
 *   as the window is open.
 * - [hidden] (onStop, also when the PiP window closes): the clock starts; when it runs out, [connected] goes false
 *   (the screens close their chat connections) and the service stops, so Android may freeze the app again.
 * - [shown] (onStart / onResume): the clock stops, [connected] is true again (the screens reconnect), the service
 *   stops.
 * Pure apart from [keepAlive] and [scope], for tests.
 */
class BackgroundChatPolicy(
    private val scope: CoroutineScope,
    private val minutes: () -> Int,
    private val keepAlive: ChatKeepAlive,
    private val wallClock: () -> Long = System::currentTimeMillis,
) {
    private var open = 0
    private var timer: Job? = null
    private var visible = true
    /** The keep-alive was started into PiP: its notification doesn't say until when yet. */
    private var startedInPip = false
    private val _connected = MutableStateFlow(true)

    /** Whether open chats should be connected: false once the app was out of sight for longer than the setting. */
    val connected: StateFlow<Boolean> = _connected.asStateFlow()

    @Synchronized fun opened() {
        open++
    }

    @Synchronized fun closed() {
        open = (open - 1).coerceAtLeast(0)
        if (open == 0) {
            timer?.cancel()
            keepAlive.stop()
        }
    }

    /** [pip]: the app is going into a picture-in-picture window, not out of sight. */
    @Synchronized fun leaving(pip: Boolean = false) {
        if (open == 0) return
        startedInPip = pip
        keepAlive.start(if (pip) null else until(minutes()), pip)
    }

    @Synchronized fun hidden() {
        visible = false
        timer?.cancel()
        if (open == 0) return
        val m = minutes()
        // Out of PiP into the background: the clock starts only now, and the notification says so.
        if (startedInPip) {
            startedInPip = false
            keepAlive.update(until(m))
        }
        if (m == ALWAYS) return
        timer = scope.launch {
            delay(m * 60_000L)
            letGo("after $m min in the background")
        }
    }

    @Synchronized fun shown() {
        visible = true
        startedInPip = false
        timer?.cancel()
        keepAlive.stop()
        if (!_connected.value) DebugLog.log(TAG, "Back in the app: chat reconnects")
        _connected.value = true
    }

    /** The notification's Disconnect button (also in PiP, where the app is still visible). */
    @Synchronized fun disconnectNow() {
        if (visible && !startedInPip) return
        timer?.cancel()
        letGo("from the notification")
    }

    private fun until(m: Int): Long? = if (m == ALWAYS) null else wallClock() + m * 60_000L

    @Synchronized private fun letGo(why: String) {
        DebugLog.log(TAG, "Chat disconnected $why")
        _connected.value = false
        keepAlive.stop()
    }

    companion object {
        private const val TAG = "chat"
        /** In [minutes]: stay connected for as long as the chat is open. */
        const val ALWAYS = -1
        const val DEFAULT_MINUTES = 5
        /** The choices Settings offers (minutes), besides [ALWAYS]. */
        val CHOICES = listOf(5, 10, 15, 30, 60)
    }
}

/** The app's [BackgroundChatPolicy], with the setting and the real keep-alive service. */
@Singleton
class BackgroundChat @Inject constructor(
    @ApplicationContext private val context: Context,
    settings: ChatDisplaySettings,
    @AppScope scope: CoroutineScope,
) : ChatKeepAlive {
    private val minutes = settings.prefs.map { it.backgroundMinutes }
        .stateIn(scope, SharingStarted.Eagerly, BackgroundChatPolicy.DEFAULT_MINUTES)

    val policy = BackgroundChatPolicy(scope, { minutes.value }, this)

    private var running = false

    override fun start(untilMs: Long?, pip: Boolean) {
        val intent = Intent(context, ChatKeepAliveService::class.java)
            .putExtra(ChatKeepAliveService.EXTRA_UNTIL, untilMs ?: 0L)
            .putExtra(ChatKeepAliveService.EXTRA_PIP, pip)
        running = try {
            ContextCompat.startForegroundService(context, intent)
            true
        } catch (e: Exception) { // Android refused a foreground service just now (ForegroundServiceStartNotAllowed)
            DebugLog.warn("chat", "Couldn't keep chat connected in the background (${e.javaClass.simpleName})")
            false
        }
    }

    override fun update(untilMs: Long?) {
        if (!running) return
        // A plain start (the app counts as in the foreground while its foreground service runs): the service only
        // changes its notification, it doesn't go into the foreground again, which Android refuses from the background.
        val intent = Intent(context, ChatKeepAliveService::class.java)
            .setAction(ChatKeepAliveService.ACTION_UPDATE)
            .putExtra(ChatKeepAliveService.EXTRA_UNTIL, untilMs ?: 0L)
        try {
            context.startService(intent)
        } catch (e: Exception) {
            DebugLog.warn("chat", "Couldn't update the chat notification (${e.javaClass.simpleName})")
        }
    }

    override fun stop() {
        if (!running) return
        running = false
        // Through the service, not stopService(): one started with startForegroundService() must reach
        // startForeground() first, or Android (8-9 above all) crashes the app; a leave-and-return within a moment
        // would otherwise do that.
        val intent = Intent(context, ChatKeepAliveService::class.java).setAction(ChatKeepAliveService.ACTION_STOP)
        try {
            context.startService(intent)
        } catch (_: Exception) {
            context.stopService(Intent(context, ChatKeepAliveService::class.java))
        }
    }
}

/**
 * The foreground service that keeps chat connected while the app is in the background (BackgroundChat). It does
 * nothing itself: the chat connections live in the screens' view models; this only keeps Android from freezing the
 * process. Its notification says until when, with a button to disconnect now.
 */
@AndroidEntryPoint
class ChatKeepAliveService : Service() {
    @Inject lateinit var chat: BackgroundChat

    override fun onBind(intent: Intent?): IBinder? = null

    private var until: Long? = null
    private var pip = false
    private var foreground = false

    override fun attachBaseContext(newBase: Context) = super.attachBaseContext(AppLanguage.wrap(newBase))

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val action = intent?.action
        if (action == null || action == ACTION_UPDATE) {
            until = intent?.getLongExtra(EXTRA_UNTIL, 0L)?.takeIf { it > 0 }
            pip = action == null && intent?.getBooleanExtra(EXTRA_PIP, false) == true
        }
        if (action == ACTION_UPDATE) {
            // Only a new text for the notification of a service already in the foreground.
            if (foreground) getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, notification(until, pip))
            else stopSelf()
            return START_NOT_STICKY
        }
        // Foreground first, whatever the command: a start through startForegroundService() must get there.
        val type = if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_REMOTE_MESSAGING else 0
        val foreground = try {
            ServiceCompat.startForeground(this, NOTIFICATION_ID, notification(until, pip), type)
            true
        } catch (e: Exception) {
            DebugLog.warn("chat", "Chat keep-alive not allowed now (${e.javaClass.simpleName})")
            false
        }
        if (action == ACTION_DISCONNECT) chat.policy.disconnectNow() // stops the service through BackgroundChat
        this.foreground = foreground && action != ACTION_STOP
        if (action == ACTION_STOP || !foreground) {
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
        return START_NOT_STICKY
    }

    private fun notification(until: Long?, pip: Boolean): android.app.Notification {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL_ID, getString(R.string.chat_background_channel), NotificationManager.IMPORTANCE_MIN))
        val open = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val disconnect = PendingIntent.getService(
            this, 1,
            Intent(this, ChatKeepAliveService::class.java).setAction(ACTION_DISCONNECT),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val text = when {
            pip -> getString(R.string.chat_background_pip)
            until != null -> getString(R.string.chat_background_until, DateFormat.getTimeFormat(this).format(Date(until)))
            else -> getString(R.string.chat_background_always)
        }
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(getString(R.string.chat_background_title))
            .setContentText(text)
            .setContentIntent(open)
            .setOngoing(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .addAction(0, getString(R.string.chat_background_disconnect), disconnect)
            .build()
    }

    companion object {
        const val EXTRA_UNTIL = "until"
        const val EXTRA_PIP = "pip"
        const val ACTION_UPDATE = "app.ultraviolet.chat.UPDATE"
        private const val ACTION_DISCONNECT = "app.ultraviolet.chat.DISCONNECT"
        const val ACTION_STOP = "app.ultraviolet.chat.STOP"
        private const val CHANNEL_ID = "chat_background"
        /** Its own number: one shared with another foreground service (the streak save has 7178) would replace that one's notification. */
        private const val NOTIFICATION_ID = 7179
    }
}
