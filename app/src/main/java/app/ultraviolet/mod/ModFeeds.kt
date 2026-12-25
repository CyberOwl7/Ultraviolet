package app.ultraviolet.mod

import app.ultraviolet.di.AppScope
import app.ultraviolet.session.SessionStore
import app.ultraviolet.twitch.helix.Suspicion
import app.ultraviolet.twitch.helix.UnbanRequest
import app.ultraviolet.twitch.moderation.ModError
import app.ultraviolet.twitch.moderation.ModEvent
import app.ultraviolet.twitch.moderation.ModFeedEvent
import app.ultraviolet.twitch.moderation.ModTypes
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

/** What Twitch pointed out about a user: how moderators have them treated ([mark]), and whether they may be evading a ban. */
data class UserFlag(val mark: Suspicion?, /** likely, possible or null. */ val evasion: String?, /** Banned in this many channels that share their bans. */ val sharedBans: Int) {
    companion object {
        /** Null for a message that says nothing against its writer. */
        fun of(e: ModEvent.SuspiciousMessage): UserFlag? =
            UserFlag(Suspicion.ofEvent(e.lowTrustStatus), e.banEvasion.takeIf { it == "likely" || it == "possible" }, e.sharedBanChannelIds.size)
                .takeIf { it != NONE }

        val NONE = UserFlag(null, null, 0)
    }
}

/** What the mod toolkit knows about one channel from EventSub (since it started listening) and the unban list. */
data class ChannelModFeed(
    val connected: Boolean = false,
    /** Messages AutoMod is holding, newest first. Twitch has no API to list them: only those held while listening. */
    val autoMod: List<ModEvent.AutoModHeld> = emptyList(),
    /** Pending unban requests, oldest first (loaded from Twitch, then kept current by events). */
    val unbanRequests: List<UnbanRequest> = emptyList(),
    val unbanRequestsLoaded: Boolean = false,
    /** Messages from users Twitch flags as suspicious, newest first. */
    val suspicious: List<ModEvent.SuspiciousMessage> = emptyList(),
    /** User ID -> how Twitch treats them (null: like anyone), of those it is known for: Twitch only tells it with an event. */
    val suspicions: Map<String, Suspicion?> = emptyMap(),
    /** User ID -> what is said about them next to their messages in chat. */
    val flags: Map<String, UserFlag> = emptyMap(),
    val shieldActive: Boolean? = null,
    /** EventSub types Twitch refused, with its reason (missing scope, not a mod any more...). */
    val problems: Map<String, String> = emptyMap(),
)

/**
 * The moderation feeds of the channels the user is looking at, shared by the channel screen and the moderation
 * screens: whoever calls [follow] keeps the channel's subscriptions alive; the state stays in memory afterwards
 * (until a logout, or the app process ends) so going back and forth doesn't lose the log or the queue.
 */
@Singleton
class ModFeeds @Inject constructor(
    private val events: ModerationEvents,
    private val actions: ModActions,
    private val session: SessionStore,
    private val history: ModHistory,
    @AppScope private val scope: CoroutineScope,
) {
    /** Event types that are listened to together, for as long as someone needs them. */
    private class Part(val types: Map<String, String>) {
        var refs = 0
        var job: Job? = null
        var connected = false
    }

    private class Feed {
        val state = MutableStateFlow(ChannelModFeed())
        val events = MutableSharedFlow<ModEvent>(extraBufferCapacity = 64)
        val queues = Part(ModTypes.queues)
        val rest = Part(ModTypes.all - ModTypes.queues.keys + ModTypes.chatOnly)
    }

    private val feeds = HashMap<String, Feed>()

    private fun feed(channelId: String): Feed = synchronized(feeds) { feeds.getOrPut(channelId) { Feed() } }

    fun state(channelId: String): StateFlow<ChannelModFeed> = feed(channelId).state.asStateFlow()

    /** Every event as it arrives (for screens that react to them, e.g. chat mode changes). */
    fun events(channelId: String): SharedFlow<ModEvent> = feed(channelId).events.asSharedFlow()

    /**
     * Keeps [channelId]'s feed running until the calling coroutine is cancelled. [queuesOnly]: without the mod log and
     * shield mode, for following many channels at once (Twitch limits how many events one connection can listen to).
     */
    suspend fun follow(channelId: String, queuesOnly: Boolean = false): Nothing {
        val feed = feed(channelId)
        val parts = if (queuesOnly) listOf(feed.queues) else listOf(feed.queues, feed.rest)
        synchronized(feeds) {
            for (part in parts) {
                part.refs++
                if (part.job?.isActive != true) part.job = scope.launch { run(channelId, feed, part) }
            }
            showConnected(feed)
        }
        try {
            awaitCancellation()
        } finally {
            synchronized(feeds) {
                for (part in parts) {
                    part.refs--
                    if (part.refs > 0) continue
                    part.job?.cancel()
                    part.job = null
                    part.connected = false
                }
                showConnected(feed)
            }
        }
    }

    /** Connected once all that is being followed is. Call with [feeds] locked. */
    private fun showConnected(feed: Feed) {
        val wanted = listOf(feed.queues, feed.rest).filter { it.refs > 0 }
        val connected = wanted.isNotEmpty() && wanted.all { it.connected }
        feed.state.update { it.copy(connected = connected) }
    }

    /**
     * Logging out: the feeds were read as that account, which moderates other channels than the next one. A screen that
     * is still open goes with the logout; the next [follow] starts over.
     */
    fun clear() = synchronized(feeds) {
        for (feed in feeds.values) {
            for (part in listOf(feed.queues, feed.rest)) {
                part.job?.cancel()
                part.job = null
                part.connected = false
            }
            feed.state.value = ChannelModFeed()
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

    /** Marks [userId] as suspicious, or takes the mark off ([suspicion] null). */
    suspend fun setSuspicion(channelId: String, userId: String, suspicion: Suspicion?): ModResult<Unit> {
        val r = actions.setSuspicion(channelId, userId, suspicion)
        if (r is ModResult.Ok) feed(channelId).state.update { it.withSuspicion(userId, suspicion) }
        return r
    }

    /** It is dealt with: now, or by someone else before. */
    private val ModResult<*>.settled: Boolean
        get() = when (this) {
            is ModResult.Ok -> true
            is ModResult.Failed -> error is ModError.Gone
        }

    private suspend fun run(channelId: String, feed: Feed, part: Part) {
        val me = session.account ?: return
        val refused = HashMap<String, String>() // since the last Connected, which follows them
        events.events(channelId, me.userId, part.types).collect { e ->
            when (e) {
                ModFeedEvent.Connected -> {
                    // What was refused before a reconnect may be allowed now.
                    val problems = refused.toMap()
                    refused.clear()
                    feed.state.update { it.copy(problems = it.problems.filterKeys { key -> key !in part.types } + problems) }
                    synchronized(feeds) {
                        part.connected = part.refs > 0
                        showConnected(feed)
                    }
                    // Requests made while nobody listened don't arrive as events.
                    if (part === feed.queues) scope.launch { loadUnbanRequests(channelId, feed) }
                }
                is ModFeedEvent.Failed -> if (e.type != ModTypes.AUTOMOD_SETTINGS) { // Logins from before its scope lack it (Scopes.chatEvents).
                    refused[e.type] = e.reason
                    feed.state.update { it.copy(problems = it.problems + (e.type to e.reason)) }
                }
                is ModFeedEvent.Event -> {
                    history.recordEvent(e.event)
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
        is ModEvent.SuspiciousMessage ->
            // Twitch may deliver an event twice.
            if (s.suspicious.any { it.messageId == e.messageId }) s else s.copy(
                suspicious = (listOf(e) + s.suspicious).take(MAX_SUSPICIOUS),
                suspicions = s.suspicions + (e.user.id to Suspicion.ofEvent(e.lowTrustStatus)),
                flags = UserFlag.of(e)?.let { s.flags + (e.user.id to it) } ?: (s.flags - e.user.id),
            )
        is ModEvent.SuspicionChanged -> s.withSuspicion(e.user.id, Suspicion.ofEvent(e.lowTrustStatus))
        is ModEvent.ShieldMode -> s.copy(shieldActive = e.active)
        // Only for the mod log (ModHistory).
        is ModEvent.Action, is ModEvent.WarningAcknowledged, is ModEvent.AutoModSettingsChanged -> s
    }

    /** [userId] is treated so from now on, their messages in the list included. */
    private fun ChannelModFeed.withSuspicion(userId: String, suspicion: Suspicion?) = copy(
        suspicions = suspicions + (userId to suspicion),
        flags = (flags[userId] ?: UserFlag.NONE).copy(mark = suspicion).let { if (it == UserFlag.NONE) flags - userId else flags + (userId to it) },
        suspicious = suspicious.map { if (it.user.id == userId) it.copy(lowTrustStatus = suspicion?.event ?: "none") else it },
    )

    private companion object {
        const val MAX_SUSPICIOUS = 300
        /** Mod log actions after which someone may chat again. (The user's own: ModActions notes them, and this could come after a new timeout.) */
        val LIFTS = setOf("unban", "untimeout")
        /** The key in [ChannelModFeed.problems] for the list of unban requests. */
        const val UNBAN_REQUESTS = "unban_requests"
        const val MAX_QUEUE = 200
    }
}
