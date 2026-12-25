package app.ultraviolet.chat

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import app.ultraviolet.debug.DebugLog
import app.ultraviolet.session.SessionStore
import app.ultraviolet.twitch.chat.AnonymousChat
import app.ultraviolet.twitch.chat.ChatEvent
import app.ultraviolet.twitch.chat.ChatRepository
import app.ultraviolet.twitch.chat.RecentMessages
import app.ultraviolet.twitch.chat.fillGaps
import app.ultraviolet.twitch.eventsub.EventSubClient
import app.ultraviolet.twitch.live.ChannelEventCards
import app.ultraviolet.twitch.live.LiveConnection
import app.ultraviolet.ui.common.epochMillis
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.onCompletion
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.launch
import kotlinx.serialization.json.contentOrNull
import java.util.concurrent.atomic.AtomicInteger
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Where a channel's live chat comes from: EventSub as the user when logged in, Twitch's IRC as an anonymous reader
 * for guests. Either way it reconnects by itself, at once when Android says the network is back
 * ([ChatNetworkWatcher]), and after a drop fills the gap from recent-messages (when Settings › Chat history
 * allows that service), as one [ChatEvent.Backfill] the receiver dedupes.
 */
@Singleton
class ChatSource @Inject constructor(
    private val session: SessionStore,
    private val repository: ChatRepository,
    private val anonymous: AnonymousChat,
    private val recent: RecentMessages,
    private val historySettings: ChatHistorySettings,
    private val network: ChatNetworkWatcher,
    private val streaks: app.ultraviolet.streaks.WatchStreaks,
    /** Redemptions for viewers (Hermes) and 7TV's live emote changes, alongside the chat. */
    private val liveExtras: app.ultraviolet.live.LiveChannelEvents,
    /** "You kept your watch streak" cards (Twitch's streak bonus on the user's points topic). */
    private val streakEarned: app.ultraviolet.streaks.StreakEarned,
    /** "Drop claimed / ready" cards (Twitch drops earned while this stream played). */
    private val drops: app.ultraviolet.drops.Drops,
    private val helix: app.ultraviolet.twitch.helix.HelixClient,
    /** Follows, moderation and the like, on channels the user owns or moderates. */
    private val activity: app.ultraviolet.live.ChannelActivity,
) {
    /**
     * Live chat of [channelId] / [login]. Collect to stay connected; cancel to leave. [resumed]: it was left for a while
     * and is read again, so what was missed is filled in as after a drop.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    fun events(channelId: String, login: String, resumed: Boolean = false): Flow<ChatEvent> {
        val me = session.account
        val cards = ChannelEventCards(channelId)
        val eventSubWorks = MutableStateFlow(me != null)
        // Known once per open chat: asked at each timeout, it made all of the chat wait for the answer.
        val modLogTold = AtomicBoolean(false)
        var via = if (me != null) "EventSub" else "anonymous IRC"
        val live = if (me != null) {
            signedIn(channelId, login, me.userId) { reason ->
                DebugLog.warn(TAG, "Twitch refused EventSub chat (${DebugLog.reason(reason)}): reading this chat over IRC instead")
                via = "IRC, EventSub refused"
                eventSubWorks.value = false // the socket may close: nothing else holds on to it
            }
        } else {
            anonymous.events(login)
        }
        return live
            .fillGaps(resumed) {
                if (!historySettings.prefs.first().loadRecent) {
                    DebugLog.log(TAG, "Reconnected; gap not filled (recent-messages is off)")
                    emptyList()
                } else {
                    runCatching { recent.fetch(login, GAP_LIMIT) }
                        .onFailure { DebugLog.warn(TAG, "Gap fill failed: ${it.javaClass.simpleName}") }
                        .getOrThrow()
                }
            }
            .onEach { e ->
                streaks.observe(channelId, e)
                // Connection states only: no names, no message text.
                when (e) {
                    ChatEvent.Connected -> DebugLog.log(TAG, "Connected ($via)")
                    is ChatEvent.Reconnecting -> DebugLog.warn(TAG, "Disconnected ($via): ${DebugLog.reason(e.reason)}; reconnecting")
                    is ChatEvent.Backfill -> DebugLog.log(TAG, "Gap fill: ${e.events.size} events from recent-messages")
                    is ChatEvent.Problem -> DebugLog.warn(TAG, "Problem ($via): ${DebugLog.reason(e.text)}")
                    else -> Unit
                }
            }
            .let { chat ->
                // EventSub lacks Twitch's first-time / returning chatter flags and the length of timeouts: read them from
                // IRC alongside (one anonymous connection for all channels).
                // The app's own cards (live events, streaks, drops) join the chat; new sources go in this one list.
                listOfNotNull(
                    chat,
                    liveExtras.chatEvents(channelId, cards),
                    if (me != null) eventSubWorks.flatMapLatest { if (it) activity.chatEvents(channelId, me.userId, cards) { modLogTold.set(true) } else emptyFlow() } else null,
                    streakEarned.chatEvents(channelId),
                    drops.chatEvents(channelId),
                    if (me != null) anonymous.extras(login) else null,
                ).merge()
            }
            .map { e ->
                // Moderators read it in the mod log's words, with who did it.
                if (e is ChatEvent.UserCleared && e.name.isNotEmpty() && modLogTold.get() && eventSubWorks.value) ChatEvent.UserCleared(e.userId, atMillis = e.atMillis) else e
            }
            .onStart { network.acquire() }
            .onCompletion { network.release() }
    }

    /**
     * Signed in: chat over EventSub. If Twitch refuses this connection the channel's chat ([ChatEvent.Problem.refusal];
     * seen with the same account watching on another device at the same time), Twitch closes the then unused socket
     * every ~10 s (4003, "connection unused") and the chat reloaded each time: instead it's read over IRC, as when
     * signed out, until the chat is opened again ([onRefused] with Twitch's reason). Sending is unaffected (Helix).
     */
    private fun signedIn(channelId: String, login: String, userId: String, onRefused: (String) -> Unit): Flow<ChatEvent> =
        channelFlow {
            val refused = CompletableDeferred<String>()
            val eventSub = launch {
                repository.events(channelId, userId).collect { e ->
                    val refusal = (e as? ChatEvent.Problem)?.refusal
                    if (refusal != null) refused.complete(refusal) else send(e)
                }
            }
            val reason = refused.await()
            eventSub.cancel() // leaving the subscriptions lets the EventSub socket close (when nothing else uses it)
            onRefused(reason)
            if ("transports" in reason) launch { logConnectionsInUse() }
            anonymous.events(login).collect { send(it) }
        }

    /**
     * Twitch refused for its limit on EventSub connections (3 per account for this app): which connections hold the
     * slots, from Twitch's list of this app's enabled subscriptions (no names: channel IDs only).
     */
    private suspend fun logConnectionsInUse() {
        val subs = runCatching { helix.getEventSubSubscriptions(status = "enabled") }.getOrElse {
            DebugLog.warn(TAG, "EventSub connections in use: couldn't list them (${it.javaClass.simpleName})")
            return
        }
        val bySession = subs.filter { it.transport.field("method") == "websocket" }.groupBy { it.transport.field("session_id").orEmpty() }
        val now = System.currentTimeMillis()
        val lines = bySession.values.mapIndexed { i, list ->
            val opened = epochMillis(list.firstNotNullOfOrNull { it.transport.field("connected_at") })
                ?.let { "opened ${(now - it) / 60_000} min ago" } ?: "opened ?"
            val types = list.map { it.type }.distinct().joinToString()
            val channels = list.mapNotNull { it.condition.field("broadcaster_user_id") }.distinct().joinToString()
            "${i + 1}) $opened: ${list.size} subscription(s) ($types), channels $channels"
        }
        DebugLog.warn(TAG, "EventSub connections in use for this account (Twitch allows 3): ${bySession.size}. " + lines.joinToString(" "))
    }

    private fun kotlinx.serialization.json.JsonObject.field(key: String): String? =
        (this[key] as? kotlinx.serialization.json.JsonPrimitive)?.contentOrNull

    private companion object {
        /** Enough for a few minutes of a busy chat; the reducer drops what is already shown. */
        const val GAP_LIMIT = 150
        const val TAG = "chat"
    }
}

/**
 * Tells the chat connections about the network while any chat is open: when the default network goes away the
 * sockets are dropped at once (so "Reconnecting…" shows instead of a silent chat), and when one comes back they
 * reconnect without waiting out their backoff.
 */
@Singleton
class ChatNetworkWatcher @Inject constructor(
    @ApplicationContext private val context: Context,
    eventSub: EventSubClient,
    anonymous: AnonymousChat,
    hermes: app.ultraviolet.twitch.live.HermesClient,
    sevenTv: app.ultraviolet.twitch.emotes.SevenTvEventApi,
    bttv: app.ultraviolet.emotes.BttvPersonalEmotes,
) {
    private val connections: List<LiveConnection> = listOf(eventSub, anonymous, hermes, sevenTv, bttv.connection)
    private val users = AtomicInteger(0)
    private var callback: ConnectivityManager.NetworkCallback? = null
    @Volatile private var current: Network? = null
    @Volatile private var lost = false

    // Chats start and end on different threads (a screen's scope, the app's): one at a time here, or a release
    // crossing an acquire could unregister the new callback and leave the old one registered for good.
    @Synchronized
    fun acquire() {
        if (users.incrementAndGet() != 1) return
        val cm = context.getSystemService(ConnectivityManager::class.java) ?: return
        val cb = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                val changed = current != null && current != network
                current = network
                if (lost || changed) {
                    DebugLog.log("chat", if (changed) "Network changed: reconnecting chat" else "Network back: reconnecting chat now")
                    lost = false
                    // A new network (Wi-Fi <-> mobile) leaves the old sockets dead: start over on this one.
                    if (changed) dropAll()
                    connections.forEach { it.reconnectNow() }
                }
            }

            override fun onLost(network: Network) {
                if (network != current) return
                current = null
                lost = true
                DebugLog.log("chat", "Network lost: dropping chat connections")
                dropAll()
            }
        }
        runCatching { cm.registerDefaultNetworkCallback(cb) }.onSuccess { callback = cb }
    }

    @Synchronized
    fun release() {
        if (users.decrementAndGet() != 0) return
        val cb = callback ?: return
        callback = null
        current = null
        lost = false
        runCatching { context.getSystemService(ConnectivityManager::class.java)?.unregisterNetworkCallback(cb) }
    }

    private fun dropAll() = connections.forEach { it.connectionLost() }
}
