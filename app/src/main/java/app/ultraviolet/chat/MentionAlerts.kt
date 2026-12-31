package app.ultraviolet.chat

import android.content.Context
import android.content.Intent
import androidx.core.net.toUri
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ProcessLifecycleOwner
import app.ultraviolet.MainActivity
import app.ultraviolet.R
import app.ultraviolet.channels.twitchChannelUrl
import app.ultraviolet.debug.DebugLog
import app.ultraviolet.di.AppScope
import app.ultraviolet.playback.NowPlaying
import app.ultraviolet.session.SessionState
import app.ultraviolet.session.SessionStore
import app.ultraviolet.storage.guardedDataStore
import app.ultraviolet.streaks.BackgroundLurk
import app.ultraviolet.twitch.chat.AnonymousChat
import app.ultraviolet.twitch.chat.ChatEvent
import app.ultraviolet.twitch.chat.ChatMessage
import app.ultraviolet.twitch.chat.Fragment
import app.ultraviolet.ui.common.PipWindow
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton

private val Context.mentionAlertStore by guardedDataStore("mention_alerts")

/**
 * Settings › Chat › "Mention alerts while away": a notification when someone @mentions the user (or replies to them)
 * in a channel playing while the app is out of sight: the stream in the background or picture-in-picture, and auto-lurks.
 * Reads those chats on the anonymous IRC connection (no extra login, nothing sent) only while the app is out of
 * sight and something plays, so it adds no work otherwise: playback already keeps the app running then. Off by
 * default. One notification per channel, with its last few mentions; a tap opens the channel.
 */
@Singleton
class MentionAlerts @Inject constructor(
    @ApplicationContext private val context: Context,
    private val session: SessionStore,
    private val nowPlaying: NowPlaying,
    private val lurk: BackgroundLurk,
    private val chat: AnonymousChat,
    @AppScope private val scope: CoroutineScope,
) {
    private val enabledKey = booleanPreferencesKey("enabled")
    val enabled: Flow<Boolean> = context.mentionAlertStore.data.map { it[enabledKey] ?: false }.distinctUntilChanged()

    suspend fun setEnabled(on: Boolean) = context.mentionAlertStore.edit { it[enabledKey] = on }

    /** Per channel login: its notification's lines, newest last. Main thread. */
    private val shown = HashMap<String, ArrayDeque<String>>()

    /** From UltravioletApp.onCreate. */
    fun start() {
        scope.launch(Dispatchers.Main) {
            combine(
                enabled,
                session.state,
                ProcessLifecycleOwner.get().lifecycle.currentStateFlow,
                PipWindow.shown,
                combine(nowPlaying.channel, lurk.sessions) { playing, lurks -> playing to lurks },
            ) { on, state, life, pip, (playing, lurks) ->
                val me = (state as? SessionState.LoggedIn)?.account?.login?.lowercase()
                // In picture-in-picture the process counts as started, but chat is out of sight: away too.
                val away = !life.isAtLeast(Lifecycle.State.STARTED) || pip
                if (!on || me == null) return@combine null
                if (!away) {
                    shown.clear() // back in the app: the next mention starts a new notification
                    return@combine null
                }
                val channels = (listOfNotNull(playing?.login) + lurks.map { it.login }).map { it.lowercase() }.toSortedSet()
                (me to channels).takeIf { channels.isNotEmpty() }
            }.distinctUntilChanged().collectLatest { watch ->
                val (me, channels) = watch ?: return@collectLatest
                DebugLog.log("chat", "Mention alerts: watching ${channels.size} chat(s) while away")
                coroutineScope {
                    channels.forEach { login ->
                        launch {
                            chat.events(login).collect { e ->
                                val m = (e as? ChatEvent.Message)?.message ?: return@collect
                                if (mentions(m, me)) notify(login, m)
                            }
                        }
                    }
                }
            }
        }
    }

    private fun notify(channel: String, m: ChatMessage) {
        if (!app.ultraviolet.notify.canPostNotifications(context)) return
        val lines = shown.getOrPut(channel) { ArrayDeque() }
        lines.addLast("${m.displayName}: ${m.text}")
        while (lines.size > MAX_LINES) lines.removeFirst()
        notifyMessages(
            context, CHANNEL_ID, R.string.mention_alerts_channel, NOTIFICATION_TAG, channel.hashCode(),
            title = context.getString(R.string.mention_alerts_title, channel),
            lines = lines,
            count = lines.size,
            open = Intent(Intent.ACTION_VIEW, twitchChannelUrl(channel).toUri(), context, MainActivity::class.java),
        )
    }

    companion object {
        private const val CHANNEL_ID = "mentions"
        private const val NOTIFICATION_TAG = "mention"
        private const val MAX_LINES = 5

        /** [m] @mentions [me] (a login, lowercase) or replies to them, and isn't their own. */
        fun mentions(m: ChatMessage, me: String): Boolean = !m.login.equals(me, ignoreCase = true) && m.addresses(me)
    }
}

/** The message @mentions [login] or replies to them. */
internal fun ChatMessage.addresses(login: String): Boolean =
    fragments.any { it is Fragment.Mention && it.login.equals(login, ignoreCase = true) } || reply?.parentUserLogin.equals(login, ignoreCase = true)
