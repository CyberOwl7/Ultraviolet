package app.ultraviolet.mod

import app.ultraviolet.di.AppScope
import app.ultraviolet.session.SessionStore
import app.ultraviolet.twitch.helix.UnbanRequest
import app.ultraviolet.twitch.moderation.ModError
import app.ultraviolet.twitch.moderation.ModEvent
import app.ultraviolet.twitch.moderation.ModFeedEvent
import app.ultraviolet.twitch.moderation.ModerationEvents
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton

/** What the mod toolkit knows about one channel from EventSub (since it started listening) and the unban list. */
data class ChannelModFeed(
    val connected: Boolean = false,
    /** Messages AutoMod is holding, newest first. Twitch has no API to list them: only those held while listening. */
    val autoMod: List<ModEvent.AutoModHeld> = emptyList(),
    /** The mod log, newest first (only actions while listening: Twitch has no API for older ones). */
    val log: List<ModEvent.Action> = emptyList(),
    /** Pending unban requests, oldest first (loaded from Twitch, then kept current by events). */
    val unbanRequests: List<UnbanRequest> = emptyList(),
    val unbanRequestsLoaded: Boolean = false,
    /** Messages from users Twitch flags as suspicious, newest first. */
    val suspicious: List<ModEvent.SuspiciousMessage> = emptyList(),
    val shieldActive: Boolean? = null,
    /** EventSub types Twitch refused, with its reason (missing scope, not a mod any more...). */
    val problems: Map<String, String> = emptyMap(),
)

/**
 * The moderation feeds of the channels the user is looking at, shared by the channel screen and the moderation
 * screens: whoever calls [follow] keeps the channel's subscriptions alive; the state stays in memory afterwards
 * (until the app process ends) so going back and forth doesn't lose the log or the queue.
 */
@Singleton
class ModFeeds @Inject constructor(
    private val events: ModerationEvents,
    private val actions: ModActions,
    private val session: SessionStore,
    @AppScope private val scope: CoroutineScope,
) {
    private class Feed {
        val state = MutableStateFlow(ChannelModFeed())
        val events = MutableSharedFlow<ModEvent>(extraBufferCapacity = 64)
        var refs = 0
        var job: Job? = null
    }

    private val feeds = HashMap<String, Feed>()

    private fun feed(channelId: String): Feed = synchronized(feeds) { feeds.getOrPut(channelId) { Feed() } }

    fun state(channelId: String): StateFlow<ChannelModFeed> = feed(channelId).state.asStateFlow()

    /** Every event as it arrives (for screens that react to them, e.g. chat mode changes). */
    fun events(channelId: String): SharedFlow<ModEvent> = feed(channelId).events.asSharedFlow()

    /** Keeps [channelId]'s feed running until the calling coroutine is cancelled. */
    suspend fun follow(channelId: String): Nothing {
        val feed = feed(channelId)
        synchronized(feeds) {
            feed.refs++
            if (feed.job?.isActive != true) feed.job = scope.launch { run(channelId, feed) }
        }
        try {
            awaitCancellation()
        } finally {
            synchronized(feeds) {
                feed.refs--
                if (feed.refs <= 0) {
                    feed.job?.cancel()
                    feed.job = null
                    feed.state.update { it.copy(connected = false) }
                }
            }
        }
    }

    /** Reloads the pending unban requests from Twitch. */
    fun reloadUnbanRequests(channelId: String) {
        val feed = feed(channelId)
        scope.launch { loadUnbanRequests(channelId, feed) }
    }

    /** Allows or denies a message AutoMod holds, and takes it out of the queue (the update event follows). */
    suspend fun resolveAutoMod(item: ModEvent.AutoModHeld, allow: Boolean): ModResult<*> {
        val r = actions.resolveAutoMod(item.messageId, allow)
        if (r.settled) feed(item.channelId).state.update { s -> s.copy(autoMod = s.autoMod.filterNot { it.messageId == item.messageId }) }
        return r
    }

    /** Approves or denies an unban request, and takes it off the list. */
    suspend fun resolveUnbanRequest(channelId: String, request: UnbanRequest, approve: Boolean, note: String?): ModResult<*> {
        val r = actions.resolveUnbanRequest(channelId, request.id, approve, note)
        if (r.settled) feed(channelId).state.update { s -> s.copy(unbanRequests = s.unbanRequests.filterNot { it.id == request.id }) }
        return r
    }

    /** It is dealt with: now, or by someone else before. */
    private val ModResult<*>.settled: Boolean
        get() = when (this) {
            is ModResult.Ok -> true
            is ModResult.Failed -> error is ModError.Gone
        }

    private suspend fun run(channelId: String, feed: Feed) {
        val me = session.account ?: return
        val refused = HashMap<String, String>() // since the last Connected, which follows them
        events.events(channelId, me.userId).collect { e ->
            when (e) {
                ModFeedEvent.Connected -> {
                    // What was refused before a reconnect may be allowed now.
                    val problems = refused.toMap()
                    refused.clear()
                    feed.state.update { it.copy(connected = true, problems = it.problems.filterKeys { key -> key == UNBAN_REQUESTS } + problems) }
                    // Requests made while nobody listened don't arrive as events.
                    scope.launch { loadUnbanRequests(channelId, feed) }
                }
                is ModFeedEvent.Failed -> {
                    refused[e.type] = e.reason
                    feed.state.update { it.copy(problems = it.problems + (e.type to e.reason)) }
                }
                is ModFeedEvent.Event -> {
                    feed.state.update { apply(it, e.event) }
                    (e.event as? ModEvent.Action)?.takeIf { it.action in LIFTS && it.moderator.id != me.userId }?.target?.let { actions.lifted(channelId, it.id) }
                    feed.events.tryEmit(e.event)
                }
            }
        }
    }

    private suspend fun loadUnbanRequests(channelId: String, feed: Feed) {
        when (val r = actions.pendingUnbanRequests(channelId)) {
            is ModResult.Ok -> feed.state.update { it.copy(unbanRequests = r.value, unbanRequestsLoaded = true, problems = it.problems - UNBAN_REQUESTS) }
            is ModResult.Failed -> feed.state.update {
                it.copy(unbanRequestsLoaded = true, problems = it.problems + (UNBAN_REQUESTS to r.error.detail))
            }
        }
    }

    private fun apply(s: ChannelModFeed, e: ModEvent): ChannelModFeed = when (e) {
        is ModEvent.Action -> s.copy(log = (listOf(e) + s.log).take(MAX_LOG))
        is ModEvent.AutoModHeld ->
            if (s.autoMod.any { it.messageId == e.messageId }) s else s.copy(autoMod = (listOf(e) + s.autoMod).take(MAX_QUEUE))
        is ModEvent.AutoModResolved -> s.copy(autoMod = s.autoMod.filterNot { it.messageId == e.messageId })
        is ModEvent.UnbanRequested ->
            if (s.unbanRequests.any { it.id == e.requestId }) s else s.copy(
                unbanRequests = s.unbanRequests + UnbanRequest(
                    id = e.requestId,
                    broadcasterId = e.channelId,
                    userId = e.user.id,
                    userLogin = e.user.login,
                    userName = e.user.name,
                    text = e.text,
                    status = "pending",
                    createdAt = e.createdAt,
                ),
            )
        is ModEvent.UnbanResolved -> s.copy(unbanRequests = s.unbanRequests.filterNot { it.id == e.requestId })
        is ModEvent.SuspiciousMessage -> s.copy(suspicious = (listOf(e) + s.suspicious).take(MAX_LOG))
        is ModEvent.ShieldMode -> s.copy(shieldActive = e.active)
        // Only for chat (live/ChannelActivity asks for them); not among this feed's subscriptions.
        is ModEvent.SuspicionChanged, is ModEvent.WarningAcknowledged, is ModEvent.AutoModSettingsChanged -> s
    }

    private companion object {
        const val MAX_LOG = 300
        /** Mod log actions after which someone may chat again. (The user's own: ModActions notes them, and this could come after a new timeout.) */
        val LIFTS = setOf("unban", "untimeout")
        /** The key in [ChannelModFeed.problems] for the list of unban requests. */
        const val UNBAN_REQUESTS = "unban_requests"
        const val MAX_QUEUE = 200
    }
}
