package app.ultraviolet.twitch.eventsub

import app.ultraviolet.twitch.TwitchApiException
import app.ultraviolet.twitch.catching
import app.ultraviolet.twitch.helix.EventSubSubscription
import app.ultraviolet.twitch.helix.HelixClient
import app.ultraviolet.twitch.live.LiveConnection
import app.ultraviolet.twitch.live.Reconnector
import app.ultraviolet.twitch.live.TextSocket
import app.ultraviolet.twitch.orElse
import app.ultraviolet.twitch.str
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import java.io.IOException

/** What a [EventSubClient.subscribe] flow emits. */
sealed interface EventSubEvent {
    /** Every subscription of this flow is active on a new connection (also after a reconnect). */
    data object Subscribed : EventSubEvent
    data class Notification(val message: EventSubMessage.Notification) : EventSubEvent
    /** Twitch refused or revoked [spec] (e.g. a missing scope); the rest of the flow keeps working. */
    data class Failed(val spec: SubscriptionSpec, val reason: String) : EventSubEvent
}

sealed interface ConnectionStatus {
    data object Idle : ConnectionStatus
    data object Connecting : ConnectionStatus
    data class Connected(val sessionId: String) : ConnectionStatus
    data class Waiting(val retryInSeconds: Int, val reason: String) : ConnectionStatus
}

/**
 * One shared EventSub WebSocket connection for the whole app (Twitch allows few connections per user, and up to
 * 300 subscriptions on each). Screens call [subscribe]; the connection opens with the first subscriber and closes
 * after the last one leaves.
 *
 * Handles keepalive timeouts (reconnects with backoff, then re-creates every subscription on the new session) and
 * `session_reconnect` (moves to the new URL without dropping subscriptions; the old socket keeps delivering until the
 * new one is welcomed).
 */
class EventSubClient(
    private val http: OkHttpClient,
    private val helix: HelixClient,
    private val scope: CoroutineScope,
    private val url: String = "wss://eventsub.wss.twitch.tv/ws",
    /** For the debug log (plain text, no names). */
    private val log: (String) -> Unit = {},
) : LiveConnection {
    private val mutex = Mutex()
    private val entries = mutableMapOf<SubscriptionSpec, Entry>()
    private var connection: Job? = null
    private var sessionId: String? = null
    /** What Twitch refused on this session, and why. */
    private val failed = mutableMapOf<SubscriptionSpec, String>()
    /**
     * Subscriptions of this app's own lost sessions, deleted once a new session is welcomed. A socket lost with its
     * network (Wi-Fi ↔ mobile) can't be closed, so Twitch keeps counting it as one of the user's 3 WebSocket
     * connections for a quarter of an hour or more; a few network switches and new sessions got 429 "number of
     * websocket transports limit exceeded". Deleting its subscriptions frees that slot at once.
     */
    private val stale = mutableListOf<String>()
    /** When [deleteOrphans] last asked Twitch (0: not yet). */
    @Volatile private var orphansCheckedAt = 0L

    private val notifications = MutableSharedFlow<EventSubMessage.Notification>(extraBufferCapacity = 1024)
    /** One flow for both, so that what was refused is always told before [EventSubEvent.Subscribed]. */
    private val signals = MutableSharedFlow<Signal>(extraBufferCapacity = 64)
    private val _status = MutableStateFlow<ConnectionStatus>(ConnectionStatus.Idle)
    val status: StateFlow<ConnectionStatus> = _status.asStateFlow()
    private val reconnect = Reconnector.seconds()
    @Volatile private var current: TextSocket? = null

    /** The network came back: skip the rest of the backoff and reconnect now (nothing happens while connected). */
    override fun reconnectNow() {
        reconnect.wakeNow()
    }

    /** The network went away: give up the socket at once instead of waiting for the keepalive timeout. */
    override fun connectionLost() {
        current?.close("Network lost")
    }

    private sealed interface Signal {
        class Refused(val event: EventSubEvent.Failed) : Signal
        /** Twitch answered for some collector's subscriptions, or for everything on a new session. */
        data object Answered : Signal
    }

    private class Entry(val spec: SubscriptionSpec) {
        var refs = 0
        var id: String? = null
        /** Twitch delivers it on this session: created, or there already (then without an [id]). */
        var active = false
        /** The session it is being created on. */
        var creating: String? = null
    }

    /** Events for [specs] while collected. Cancel collection to unsubscribe. */
    fun subscribe(specs: List<SubscriptionSpec>): Flow<EventSubEvent> = channelFlow {
        launch(start = CoroutineStart.UNDISPATCHED) {
            notifications.collect { n ->
                if (specs.any { it.matches(n.subscriptionType, n.condition) }) send(EventSubEvent.Notification(n))
            }
        }
        // Told once on each session, whoever's request completed what this collector wants: one that shares subscriptions
        // still being created for another (who may have left since) waited for good otherwise.
        var told: String? = null
        launch(start = CoroutineStart.UNDISPATCHED) {
            signals.collect { s ->
                when (s) {
                    is Signal.Refused -> if (s.event.spec in specs) send(s.event)
                    Signal.Answered -> {
                        val session = mutex.withLock { sessionId.takeIf { answered(specs) } }
                        if (session != null && session != told) {
                            told = session
                            send(EventSubEvent.Subscribed)
                        }
                    }
                }
            }
        }
        // Refused for someone else before: not asked for again on this session, so said here.
        mutex.withLock { specs.mapNotNull { s -> failed[s]?.let { EventSubEvent.Failed(s, it) } } }.forEach { send(it) }
        // Not cancellable, and with the clean-up below in place right after it: a collector that leaves while its
        // subscriptions are being created must not keep them, and the connection, open for good.
        val (session, toCreate) = withContext(NonCancellable) { register(specs) }
        try {
            if (session != null) {
                // In the client's scope: one under way when this collector leaves is finished, for whoever shares it by then,
                // or deleted again.
                scope.launch {
                    createAll(session, toCreate)
                    signals.emit(Signal.Answered)
                }.join()
            }
            awaitCancellation()
        } finally {
            withContext(NonCancellable) { unregister(specs) }
        }
    }

    /** Twitch said yes or no to every one of [specs] on this session. Call with [mutex] held. */
    private fun answered(specs: List<SubscriptionSpec>): Boolean = specs.all { entries[it]?.active == true || it in failed }

    /** Adds references. The live session (null: none yet, the next one creates everything) and what is new on it. */
    private suspend fun register(specs: List<SubscriptionSpec>): Pair<String?, List<Entry>> = mutex.withLock {
        val toCreate = mutableListOf<Entry>()
        for (spec in specs) {
            val entry = entries.getOrPut(spec) { Entry(spec) }
            entry.refs++
            if (entry.refs == 1) toCreate += entry
        }
        if (connection?.isActive != true) {
            _status.value = ConnectionStatus.Connecting
            connection = scope.launch { connectionLoop() }
        }
        sessionId to toCreate
    }

    private suspend fun unregister(specs: List<SubscriptionSpec>) {
        val toDelete = mutableListOf<String>()
        mutex.withLock {
            for (spec in specs) {
                val entry = entries[spec] ?: continue
                entry.refs--
                if (entry.refs <= 0) {
                    entries.remove(spec)
                    failed.remove(spec)
                    entry.id?.let { toDelete += it }
                }
            }
            if (entries.isEmpty()) {
                connection?.cancel()
                connection = null
                sessionId = null
                _status.value = ConnectionStatus.Idle
                // Closing the socket ends its subscriptions, unless the close can't reach Twitch (no network):
                // deleting them too frees the connection slot either way.
            }
        }
        toDelete.forEach { runCatching { helix.deleteSubscription(it) } }
    }

    /** Creates [list], started in its order, [CREATE_AT_ONCE] at a time: a chat is several, a moderator's or streamer's 20. */
    private suspend fun createAll(session: String, list: List<Entry>) = coroutineScope {
        val permits = Semaphore(CREATE_AT_ONCE)
        for (entry in list) {
            permits.acquire()
            launch { try { create(session, entry) } finally { permits.release() } }
        }
    }

    private suspend fun create(session: String, entry: Entry) {
        // The session was left meanwhile (the socket dropped), or the entry isn't wanted any more: nothing to
        // create. The next session creates what is still wanted.
        val needed = mutex.withLock {
            (isCurrent(session, entry) && !entry.active && entry.creating != session).also { if (it) entry.creating = session }
        }
        if (!needed) return
        try {
            createOn(session, entry)
        } finally {
            withContext(NonCancellable) { mutex.withLock { if (entry.creating == session) entry.creating = null } }
        }
        // Twitch moved the socket to a new session while this was out (session_reconnect), so it went to the old one:
        // asked for again, or a chat opened in that moment stayed silent until the next reconnect.
        val moved = mutex.withLock {
            sessionId?.takeIf { it != session && isCurrent(it, entry) && !entry.active && entry.creating == null && entry.spec !in failed }
        }
        if (moved != null) create(moved, entry)
    }

    private suspend fun createOn(session: String, entry: Entry) {
        catching {
            val created = createPatiently(session, entry)
            val kept = mutex.withLock {
                isCurrent(session, entry).also {
                    if (it) {
                        entry.id = created.id
                        entry.active = true
                        failed.remove(entry.spec)
                    }
                }
            }
            // Created for a session already left (the socket dropped while this request was out), or for an
            // entry no longer wanted: delete it. Dropped silently, it stayed "enabled" on the dead session for
            // days and held one of the user's 3 WebSocket connection slots (debug log: three such leftovers,
            // one subscription each, opened 15 h to 5 days earlier: every new session got 429).
            if (!kept) runCatching { helix.deleteSubscription(created.id) }
        }.orElse { e ->
            val reason = (e as? TwitchApiException)?.message ?: e.toString()
            if ((e as? TwitchApiException)?.status == 409) {
                // Already subscribed on this session.
                mutex.withLock { if (isCurrent(session, entry)) entry.active = true }
                return
            }
            // A request that failed because its session went away while it was out (the network dropped, so the
            // socket and this request went together) is no refusal: the next session subscribes again. Reported
            // as one, chat fell back to anonymous IRC for the rest of its time on screen.
            val refused = mutex.withLock { isCurrent(session, entry).also { if (it) failed[entry.spec] = reason } }
            if (refused) signals.emit(Signal.Refused(EventSubEvent.Failed(entry.spec, reason)))
        }
    }

    /**
     * Asks Twitch for [entry]; twice more when the network or Twitch's server failed, as a type given up on is missing
     * until the socket reconnects (all subs and raids, for one). A refusal is an answer: that isn't repeated.
     */
    private suspend fun createPatiently(session: String, entry: Entry): EventSubSubscription {
        for (wait in RETRY_AFTER_MS) {
            try {
                return helix.createWebSocketSubscription(entry.spec.type, entry.spec.version, entry.spec.condition, session)
            } catch (e: IOException) {
                if (e is TwitchApiException && e.status < 500) throw e
                delay(wait)
                if (!mutex.withLock { isCurrent(session, entry) }) throw e
            }
        }
        return helix.createWebSocketSubscription(entry.spec.type, entry.spec.version, entry.spec.condition, session)
    }

    /** Whether [session] is still the live session and [entry] still the wanted subscription. Call with [mutex] held. */
    private fun isCurrent(session: String, entry: Entry): Boolean = sessionId == session && entries[entry.spec] === entry

    // ---- Connection --------------------------------------------------------------------------------------------

    private suspend fun connectionLoop() {
        var nextUrl = url
        var fresh = true
        var draining: Job? = null
        while (currentCoroutineContext().isActive) {
            val socket = TextSocket.open(http, nextUrl)
            current = socket
            val outcome = try {
                readSession(socket, fresh, onWelcome = { draining?.cancel(); reconnect.connected() })
            } catch (e: TimeoutCancellationException) {
                socket.close()
                Outcome.Lost("No message from Twitch for too long")
            } catch (e: CancellationException) {
                socket.close()
                draining?.cancel()
                throw e
            } catch (e: Exception) {
                socket.close()
                Outcome.Lost(e.message ?: e.toString())
            }
            when (outcome) {
                is Outcome.Reconnect -> {
                    // Keep reading the old socket until the new one says welcome.
                    val old = socket
                    draining = scope.launch {
                        try {
                            for (text in old.incoming) dispatch(text)
                        } catch (_: Exception) {
                        } finally {
                            old.close()
                        }
                    }
                    nextUrl = outcome.url
                    fresh = false
                }
                is Outcome.Lost -> {
                    mutex.withLock {
                        sessionId = null
                        failed.clear() // the next session asks again
                        entries.values.forEach { e ->
                            e.id?.let { if (stale.size < MAX_STALE) stale += it }
                            e.id = null
                            e.active = false
                        }
                    }
                    val wait = reconnect.nextWaitSeconds()
                    _status.value = ConnectionStatus.Waiting(wait, outcome.reason)
                    reconnect.pauseSeconds(wait)
                    _status.value = ConnectionStatus.Connecting
                    nextUrl = url
                    fresh = true
                }
            }
        }
    }

    private sealed interface Outcome {
        data class Reconnect(val url: String) : Outcome
        data class Lost(val reason: String) : Outcome
    }

    private suspend fun readSession(socket: TextSocket, fresh: Boolean, onWelcome: () -> Unit): Outcome {
        var keepalive = 10
        while (true) {
            // Twitch sends something at least every keepalive interval; silence longer than that means a dead socket.
            val text = withTimeout((keepalive + KEEPALIVE_GRACE_SECONDS) * 1000L) { socket.incoming.receiveCatching() }
                .getOrNull() ?: return Outcome.Lost(socket.lostReason() ?: "Connection closed")
            when (val message = runCatching { EventSubMessage.parse(text) }.getOrNull()) {
                is EventSubMessage.Welcome -> {
                    keepalive = message.keepaliveTimeoutSeconds
                    onWelcome()
                    val toCreate = mutex.withLock {
                        sessionId = message.sessionId
                        // Moved here from the last session, with its subscriptions: only what was opened in between is
                        // missing (one being created on the old session right now sees to itself, see create).
                        if (fresh) entries.values.toList()
                        else entries.values.filter { !it.active && it.creating == null && it.spec !in failed }
                    }
                    _status.value = ConnectionStatus.Connected(message.sessionId)
                    // Twitch closes a session that gets no subscription within 10 seconds, so create them right away
                    // (after freeing the slots of this app's own lost sessions, which takes a moment).
                    scope.launch {
                        // Both wait a few seconds at most (the new session must subscribe within 10 s).
                        withTimeoutOrNull(CLEANUP_WAIT_MS) {
                            coroutineScope {
                                launch { deleteStale() }
                                launch { deleteOrphans(message.sessionId) }
                            }
                        }
                        createAll(message.sessionId, toCreate)
                        signals.emit(Signal.Answered)
                    }
                }
                is EventSubMessage.Reconnect -> return Outcome.Reconnect(message.reconnectUrl)
                is EventSubMessage.Notification -> notifications.emit(message)
                is EventSubMessage.Revocation -> {
                    val reason = "Revoked: ${message.status}"
                    val entry = mutex.withLock {
                        entries.values.firstOrNull { it.spec.matches(message.subscriptionType, message.condition) }?.also {
                            it.id = null
                            it.active = false
                            failed[it.spec] = reason
                        }
                    }
                    if (entry != null) signals.emit(Signal.Refused(EventSubEvent.Failed(entry.spec, reason)))
                }
                EventSubMessage.Keepalive, is EventSubMessage.Unknown, null -> Unit
            }
        }
    }

    /**
     * Deletes this app's subscriptions left on other WebSocket sessions opened over [ORPHAN_AGE_MS] ago: no phone or
     * tablet keeps one socket that long, but Twitch counts such a session against the user's 3 connections until
     * its subscriptions go. Checked at most every [ORPHAN_CHECK_EVERY_MS]. A live session on another device is newer
     * than that, so it's left alone.
     */
    private suspend fun deleteOrphans(current: String) {
        val now = System.currentTimeMillis()
        if (now - orphansCheckedAt < ORPHAN_CHECK_EVERY_MS) return
        orphansCheckedAt = now
        val subs = runCatching { helix.getEventSubSubscriptions(status = "enabled") }.getOrNull() ?: return
        val old = subs.filter { s ->
            val opened = s.transport.str("connected_at")?.let { runCatching { java.time.Instant.parse(it).toEpochMilli() }.getOrNull() }
            s.transport.str("method") == "websocket" && s.transport.str("session_id") != current &&
                opened != null && opened < now - ORPHAN_AGE_MS
        }
        if (old.isEmpty()) return
        val sessions = old.mapNotNull { it.transport.str("session_id") }.distinct().size
        log("Deleting ${old.size} leftover EventSub subscription(s) on $sessions connection(s) opened over ${ORPHAN_AGE_MS / 3_600_000} h ago (they held Twitch's connection slots)")
        deleteAll(old.map { it.id })
    }

    /** Deletes the [stale] subscriptions. Waits at most [STALE_WAIT_MS] (the new session must subscribe within 10 s). */
    private suspend fun deleteStale() {
        val ids = mutex.withLock { stale.toList().also { stale.clear() } }
        withTimeoutOrNull(STALE_WAIT_MS) { deleteAll(ids) }
    }

    /**
     * Deletes these subscriptions side by side (best effort: Twitch may have removed them already). A caller that stops
     * waiting doesn't stop them.
     */
    private suspend fun deleteAll(ids: List<String>) =
        ids.map { id -> scope.launch { runCatching { helix.deleteSubscription(id) } } }.joinAll()

    private suspend fun dispatch(text: String) {
        val message = runCatching { EventSubMessage.parse(text) }.getOrNull()
        if (message is EventSubMessage.Notification) notifications.emit(message)
    }

    /** The EventSub wording for why [this] socket ended. */
    private fun TextSocket.lostReason(): String? = when (val e = end) {
        is TextSocket.End.Closed -> "Closed by Twitch (${e.code}${if (e.text.isNotEmpty()) ", ${e.text}" else ""})"
        is TextSocket.End.Failed -> e.error.message ?: e.error.toString()
        else -> closeReason
    }

    private companion object {
        const val KEEPALIVE_GRACE_SECONDS = 5
        /** At most this many [stale] ids kept (Twitch allows 300 subscriptions per connection). */
        const val MAX_STALE = 300
        const val STALE_WAIT_MS = 3_000L
        /** Subscriptions asked for side by side (OkHttp sends at most five requests to one host at once: room for others). */
        const val CREATE_AT_ONCE = 3
        /** Waits before asking again for a subscription that failed on the way (not one Twitch refused). */
        val RETRY_AFTER_MS = longArrayOf(1_000, 3_000)
        /** How long the leftover clean-up may hold up a new session's subscriptions. */
        const val CLEANUP_WAIT_MS = 4_000L
        const val ORPHAN_AGE_MS = 12 * 3_600_000L
        const val ORPHAN_CHECK_EVERY_MS = 3_600_000L
    }
}
