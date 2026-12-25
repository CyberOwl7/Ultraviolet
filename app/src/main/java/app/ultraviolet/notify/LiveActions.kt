package app.ultraviolet.notify

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.annotation.StringRes
import androidx.core.net.toUri
import app.ultraviolet.MainActivity
import app.ultraviolet.R
import app.ultraviolet.debug.DebugLog
import app.ultraviolet.di.AppScope
import app.ultraviolet.multi.MultiStreams
import app.ultraviolet.playback.BackgroundListen
import app.ultraviolet.streaks.BackgroundLurk
import app.ultraviolet.streaks.StreakWorker
import app.ultraviolet.streaks.UserLurk
import app.ultraviolet.twitch.TwitchJson
import app.ultraviolet.twitch.catching
import app.ultraviolet.twitch.helix.Stream
import app.ultraviolet.twitch.orElse
import dagger.hilt.android.AndroidEntryPoint
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import javax.inject.Inject

/** The buttons on a notification about a live stream; none of them opens the app. */
enum class LiveAction(@StringRes val label: Int, @StringRes val working: Int) {
    /** Watched in the background, muted and in the lowest quality (BackgroundLurk). */
    Lurk(R.string.live_action_lurk, R.string.live_action_lurk_working),
    /** Only its sound, with the media controls (BackgroundListen). */
    Listen(R.string.live_action_listen, R.string.live_action_listen_working),
    /** Added to the multi-view, for later. */
    MultiView(R.string.live_action_multi, R.string.live_action_multi_working),
}

/** The buttons for [s]: without an account there is no lurk to count. */
internal fun liveActions(canLurk: Boolean): List<LiveAction> = LiveAction.entries.filter { it != LiveAction.Lurk || canLurk }

internal fun liveActionIntent(context: Context, action: LiveAction, s: Stream): PendingIntent = PendingIntent.getBroadcast(
    context, 0,
    // The address tells the channels' intents apart; nothing reads it.
    Intent(context, LiveActionReceiver::class.java).setAction(action.name).setData("live:${s.userId}".toUri())
        .putExtra(LiveActionReceiver.EXTRA_STREAM, TwitchJson.encodeToString(Stream.serializer(), s)),
    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
)

/** A notification's tap that opens the multi-view (MainActivity, through IncomingIntent). */
object OpenMultiView {
    const val EXTRA = "app.ultraviolet.OPEN_MULTI_VIEW"

    /** Asked for and not opened yet: AppNav opens it once the screens are up. */
    val pending = MutableStateFlow(false)

    fun handle(intent: Intent) {
        if (intent.getBooleanExtra(EXTRA, false)) pending.value = true
    }

    fun intent(context: Context): PendingIntent = PendingIntent.getActivity(
        context, EXTRA.hashCode(),
        Intent(context, MainActivity::class.java).setAction(Intent.ACTION_MAIN).putExtra(EXTRA, true),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )
}

/** Does what a [LiveAction] says, and tells how it went on the notification it came from. */
class LiveActions @Inject constructor(
    @ApplicationContext private val context: Context,
    private val lurk: BackgroundLurk,
    private val listen: BackgroundListen,
    private val multi: MultiStreams,
) {
    private val manager: NotificationManager? = context.getSystemService(NotificationManager::class.java)

    suspend fun run(action: LiveAction, s: Stream) {
        val id = s.userId.hashCode()
        // As it is shown, with its picture and buttons: what is said about the button goes on top of that.
        val shown = manager?.activeNotifications?.firstOrNull { it.id == id && it.tag == null }?.notification ?: return
        say(id, shown, context.getString(action.working), buttons = false)
        val done = catching {
            withTimeoutOrNull(LIMIT_MS) {
                when (action) {
                    LiveAction.Lurk -> lurk(id, shown, s)
                    LiveAction.Listen -> listen(id, shown, s)
                    LiveAction.MultiView -> addToMulti(id, shown, s)
                }
            }
        }.orElse { e ->
            DebugLog.warn("live-check", "Button ${action.name} failed (${e.javaClass.simpleName})")
            null
        }
        if (done == null) say(id, shown, context.getString(R.string.live_action_failed))
    }

    private suspend fun lurk(id: Int, shown: Notification, s: Stream) {
        val problem = when (lurk.startByUser(s)) {
            // The lurk's own notification takes over.
            UserLurk.Started, UserLurk.Already -> { manager?.cancel(id); return }
            UserLurk.Watching -> R.string.live_action_lurk_watching
            UserLurk.Full -> R.string.live_action_lurk_full
            UserLurk.Failed -> R.string.live_action_failed
        }
        // Opened from here, the stream lurks in the app instead.
        say(id, shown, context.getString(problem), tap = StreakWorker.open(context, s.userLogin, lurk = true))
    }

    private suspend fun listen(id: Int, shown: Notification, s: Stream) {
        when (listen.start(s)) {
            BackgroundListen.Result.Playing -> manager?.cancel(id) // the player's notification takes over
            BackgroundListen.Result.Offline -> say(id, shown, context.getString(R.string.live_action_over))
            BackgroundListen.Result.Failed -> say(id, shown, context.getString(R.string.live_action_failed))
        }
    }

    private suspend fun addToMulti(id: Int, shown: Notification, s: Stream) {
        val added = multi.add(s.userLogin)
        val text = if (added) context.getString(R.string.live_action_multi_done, multi.current().logins.size, MultiStreams.MAX)
        else context.getString(R.string.live_action_multi_full, MultiStreams.MAX)
        say(id, shown, text, tap = OpenMultiView.intent(context), buttons = !added)
    }

    /** [shown] again, silently, with [text] in place of its own; [tap]: what a tap does instead. */
    private fun say(id: Int, shown: Notification, text: String, tap: PendingIntent? = null, buttons: Boolean = true) {
        // (A copy: the builder changes the notification it is given.)
        val builder = Notification.Builder.recoverBuilder(context, shown.clone())
            .setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(text))
            .setOnlyAlertOnce(true)
        if (tap != null) builder.setContentIntent(tap)
        val said = builder.build()
        // (Taken off the finished one: the builder puts the old buttons back when it is given none.)
        if (!buttons) said.actions = null
        runCatching { manager?.notify(id, said) }
    }

    private companion object {
        /** Android's leave to start playing in the background after a tap on a notification lasts about half a minute. */
        const val LIMIT_MS = 25_000L
    }
}

/** Receives the taps on a [LiveAction]. */
@AndroidEntryPoint
class LiveActionReceiver : BroadcastReceiver() {
    @Inject lateinit var actions: LiveActions
    @Inject @AppScope lateinit var scope: CoroutineScope

    override fun onReceive(context: Context, intent: Intent) {
        val action = LiveAction.entries.firstOrNull { it.name == intent.action } ?: return
        val stream = intent.getStringExtra(EXTRA_STREAM)?.let { runCatching { TwitchJson.decodeFromString(Stream.serializer(), it) }.getOrNull() } ?: return
        val pending = goAsync()
        scope.launch {
            try {
                actions.run(action, stream)
            } finally {
                pending.finish()
            }
        }
    }

    internal companion object {
        const val EXTRA_STREAM = "stream"
    }
}
