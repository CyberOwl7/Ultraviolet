package app.ultraviolet.twitch.live

import app.ultraviolet.twitch.TwitchJson
import app.ultraviolet.twitch.int
import app.ultraviolet.twitch.obj
import app.ultraviolet.twitch.playback.PlaybackResolver
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.channels.BufferOverflow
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
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import okhttp3.OkHttpClient
import java.time.Instant
import java.util.UUID

/** What a [HermesClient.topic] flow emits. */
sealed interface HermesEvent {
    val topic: String

    /** Twitch accepted the topic on the current connection (again after every reconnect). */
    data class Subscribed(override val topic: String) : HermesEvent

    /** One message on the topic: the old PubSub payload, [type] being its `type` field. */
    data class Message(override val topic: String, val type: String, val payload: JsonObject) : HermesEvent

    /**
     * Twitch refused the topic (e.g. `SUB007` unauthorized, `SUB002` invalid topic), or it needs a login the app
     * doesn't have (`NO_LOGIN`, `AUTH_FAILED`). The flow stays open and tries again after the next reconnect.
     */
    data class Refused(override val topic: String, val code: String) : HermesEvent
}

sealed interface HermesStatus {
    data object Idle : HermesStatus
    data object Connecting : HermesStatus
    data class Connected(val authenticated: Boolean) : HermesStatus
    data class Waiting(val retryInSeconds: Int, val reason: String) : HermesStatus
}

/**
 * Twitch's **Hermes** WebSocket (`wss://hermes.twitch.tv/v1`), which its website uses since PubSub was retired. It
 * carries the old PubSub topics (`polls.<channel>`, `predictions-channel-v1.<channel>`, ...) inside its own envelope.
 * Not a public API: nothing here is documented by Twitch. The protocol below was observed on the live service from
 * this project (2026-11-25) and matches open-source clients (OldTwitch's notes, lurkloot, wubloader):
 *
 * - server → `{"type":"welcome","welcome":{"keepaliveSec":15,"recoveryUrl":…,"sessionId":…}}`, then
 *   `{"type":"keepalive"}` every `keepaliveSec` (plus WebSocket pings, answered by OkHttp);
 * - client → `{"type":"authenticate","id":X,"authenticate":{"token":…}}` → `authenticateResponse` with
 *   `parentId` X and `result` "ok" or "error" (`AUTH002` bad token; the socket stays usable anonymously);
 * - client → `{"type":"subscribe","id":F,"subscribe":{"id":S,"type":"pubsub","pubsub":{"topic":T}}}` →
 *   `subscribeResponse` (`parentId` F, `result` "ok" or "error" + `errorCode`: SUB001 id too long, SUB002 invalid
 *   topic, SUB007 unauthorized); `{"type":"unsubscribe","id":…,"unsubscribe":{"id":S}}`;
 * - a Twitch extension's topic goes as `"type":"extension","extension":{"topic":T,"token":<the extension's JWT>}`
 *   (accepted signed out on 2026-12-26); its messages come like the others;
 * - server → `{"type":"notification","notification":{"subscription":{"id":S},"type":"pubsub","pubsub":"<json>"}}`;
 * - server → `subscriptionRevocation` (lurkloot) and `{"type":"reconnect","reconnect":{"url":…}}` (seen in other
 *   clients' code, not by us): handled by re-subscribing / reconnecting.
 *
 * One connection for the whole app, opened with the first [topic] collector and closed after the last one leaves.
 * Topics are reference-counted. The socket authenticates with [authToken] (the twitch.tv *web* login's token; the
 * app's own Helix token is for another client ID) when there is one; topics marked `auth` are only requested on an
 * authenticated socket. Everything fails softly: a refused topic is reported to its collector and logged via [log]
 * (no tokens, no message contents), never thrown.
 */
class HermesClient(
    private val http: OkHttpClient,
    private val scope: CoroutineScope,
    private val authToken: () -> String? = { null },
    private val log: (String) -> Unit = {},
    private val url: String = "wss://hermes.twitch.tv/v1?clientId=${PlaybackResolver.WEB_PLAYER_CLIENT_ID}",
    private val newId: () -> String = { UUID.randomUUID().toString() },
    private val authWaitMs: Long = 8_000,
) : LiveConnection {
    private class Entry(val topic: String, val auth: Boolean, var extensionToken: String?) {
        var refs = 0
        /** The subscription ID on the current socket, once requested. */
        var subId: String? = null
        var state: State = State.Pending
        var revoked = false
        var refusal: String? = null
    }

    private enum class State { Pending, Requested, Active, Refused }

    /** One socket's state, from its welcome on. */
    private class Session(val socket: TextSocket) {
        var ready = false
        var authenticated = false
        var authFrame: String? = null
        val frames = HashMap<String, String>() // subscribe frame ID -> topic
        val subs = HashMap<String, String>() // subscription ID -> topic
    }

    private val lock = Any()
    private val entries = HashMap<String, Entry>()
    private var connection: Job? = null
    private var session: Session? = null
    private val reconnect = Reconnector.seconds()

    private val events = MutableSharedFlow<HermesEvent>(extraBufferCapacity = 512, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    private val _status = MutableStateFlow<HermesStatus>(HermesStatus.Idle)
    val status: StateFlow<HermesStatus> = _status.asStateFlow()

    /**
     * Events of [topic] while collected; [auth] = it needs the logged-in socket (e.g. `community-points-user-v1`). A topic of
     * a Twitch extension (`channel-ext-v1.…`) goes with the [extensionToken] Twitch gave the extension.
     */
    fun topic(topic: String, auth: Boolean = false, extensionToken: String? = null): Flow<HermesEvent> = channelFlow {
        launch(start = CoroutineStart.UNDISPATCHED) {
            events.collect { if (it.topic == topic) send(it) }
        }
        val already = register(topic, auth, extensionToken)
        if (already != null) send(already)
        try {
            awaitCancellation()
        } finally {
            unregister(topic)
        }
    }

    /** The network came back: skip the rest of the backoff (nothing happens while connected). */
    override fun reconnectNow() {
        reconnect.wakeNow()
    }

    /** The network went away, or the login changed: drop the socket now; it reconnects (and re-authenticates). */
    override fun connectionLost() {
        synchronized(lock) { session }?.socket?.close("Dropped by the app")
    }

    /** Adds a reference; requests the topic if the socket is ready. Returns the topic's known outcome for a new collector. */
    private fun register(topic: String, auth: Boolean, extensionToken: String?): HermesEvent? = synchronized(lock) {
        val entry = entries.getOrPut(topic) { Entry(topic, auth, extensionToken) }
        // They run out: the newest one is for the next reconnect, or for asking again where Twitch refused the one before.
        val again = extensionToken != null && extensionToken != entry.extensionToken && entry.state == State.Refused
        if (extensionToken != null) entry.extensionToken = extensionToken
        entry.refs++
        if (connection?.isActive != true) {
            _status.value = HermesStatus.Connecting
            connection = scope.launch { connectionLoop() }
        }
        val s = session
        if ((entry.refs == 1 || again) && s != null && s.ready) {
            entry.revoked = false
            request(s, entry)
        }
        when (entry.state) {
            State.Active -> HermesEvent.Subscribed(topic)
            State.Refused -> HermesEvent.Refused(topic, entry.refusal ?: "REFUSED")
            else -> null
        }
    }

    private fun unregister(topic: String) {
        synchronized(lock) {
            val entry = entries[topic] ?: return
            entry.refs--
            if (entry.refs > 0) return
            entries.remove(topic)
            val s = session
            val subId = entry.subId
            // (When it was the last topic the socket closes, which ends its subscriptions anyway.)
            if (entries.isNotEmpty() && s != null && subId != null && (entry.state == State.Active || entry.state == State.Requested)) {
                s.subs.remove(subId)
                s.socket.send(frame("unsubscribe") { putJsonObject("unsubscribe") { put("id", subId) } })
            }
            if (entries.isEmpty()) {
                connection?.cancel()
                connection = null
                session?.socket?.close()
                session = null
                _status.value = HermesStatus.Idle
            }
        }
    }

    // ---- Connection --------------------------------------------------------------------------------------------

    private suspend fun connectionLoop() {
        var nextUrl = url
        while (currentCoroutineContext().isActive) {
            val socket = TextSocket.open(http, nextUrl, mapOf("Origin" to "https://www.twitch.tv"))
            val s = Session(socket)
            val own = currentCoroutineContext()
            synchronized(lock) { if (own.isActive) session = s } // stopped meanwhile: another loop's may be there already
            val outcome = try {
                readSession(s, onWelcome = reconnect::connected)
            } catch (e: TimeoutCancellationException) {
                Outcome.Lost("No keepalive from Twitch")
            } catch (e: CancellationException) {
                socket.close()
                throw e
            } catch (e: Exception) {
                Outcome.Lost(e.javaClass.simpleName)
            }
            socket.close()
            synchronized(lock) {
                if (session === s) {
                    session = null
                    entries.values.forEach {
                        it.subId = null
                        it.state = State.Pending
                        it.revoked = false
                    }
                }
            }
            when (outcome) {
                is Outcome.Reconnect -> {
                    log("Hermes asked to reconnect")
                    nextUrl = outcome.url
                    reconnect.pause(reconnect.nextMoveMs())
                }
                is Outcome.Lost -> {
                    val wait = reconnect.nextWaitSeconds()
                    log("Hermes disconnected (${outcome.reason}); retrying in $wait s")
                    _status.value = HermesStatus.Waiting(wait, outcome.reason)
                    reconnect.pauseSeconds(wait)
                    _status.value = HermesStatus.Connecting
                    nextUrl = url
                }
            }
        }
    }

    private sealed interface Outcome {
        data class Reconnect(val url: String) : Outcome
        data class Lost(val reason: String) : Outcome
    }

    private suspend fun readSession(s: Session, onWelcome: () -> Unit): Outcome {
        var keepalive = DEFAULT_KEEPALIVE_SECONDS
        while (true) {
            // Twitch sends a keepalive every keepaliveSec; twice that in silence means the socket is dead.
            val text = withTimeout((keepalive * 2 + GRACE_SECONDS) * 1000L) { s.socket.incoming.receiveCatching() }
                .getOrNull() ?: return Outcome.Lost(s.socket.closeReason ?: "Connection closed")
            val message = runCatching { TwitchJson.parseToJsonElement(text).jsonObject }.getOrNull() ?: continue
            when (message.str("type")) {
                "welcome" -> {
                    keepalive = message.obj("welcome")?.int("keepaliveSec")?.takeIf { it in 1..300 } ?: DEFAULT_KEEPALIVE_SECONDS
                    onWelcome()
                    welcome(s)
                }
                "authenticateResponse" -> if (message.str("parentId") == s.authFrame) {
                    val ok = message.obj("authenticateResponse")?.str("result") == "ok"
                    if (!ok) log("Hermes refused the web login (${message.obj("authenticateResponse")?.str("errorCode") ?: "?"}); going on without it")
                    ready(s, ok)
                }
                "subscribeResponse" -> subscribeResponse(s, message)
                "notification" -> notification(s, message)
                "subscriptionRevocation" -> revocation(s, message)
                "reconnect" -> {
                    val next = message.obj("reconnect")?.str("url")
                    if (next != null && next.startsWith("wss://hermes.twitch.tv/")) return Outcome.Reconnect(next)
                    return Outcome.Lost("Reconnect requested")
                }
                else -> Unit // keepalive, unsubscribeResponse, anything new
            }
        }
    }

    private fun welcome(s: Session) {
        val token = runCatching { authToken() }.getOrNull()
        if (token.isNullOrBlank()) {
            ready(s, authenticated = false)
            return
        }
        val id = newId()
        synchronized(lock) { s.authFrame = id }
        s.socket.send(frame("authenticate", id) { putJsonObject("authenticate") { put("token", token) } })
        // No answer in time: carry on anonymously rather than leave every topic waiting.
        scope.launch {
            delay(authWaitMs)
            if (synchronized(lock) { !s.ready && session === s }) {
                log("Hermes didn't answer the login in time; going on without it")
                ready(s, authenticated = false)
            }
        }
    }

    /** The socket can take subscriptions: request every topic (those needing a login only when [authenticated]). */
    private fun ready(s: Session, authenticated: Boolean) {
        synchronized(lock) {
            if (s.ready || session !== s) return
            s.ready = true
            s.authenticated = authenticated
            _status.value = HermesStatus.Connected(authenticated)
            entries.values.forEach { request(s, it) }
        }
    }

    /** Under [lock]. */
    private fun request(s: Session, entry: Entry) {
        if (entry.auth && !s.authenticated) {
            refuse(entry, if (s.authFrame == null) "NO_LOGIN" else "AUTH_FAILED")
            return
        }
        val subId = newId()
        val frameId = newId()
        entry.subId = subId
        entry.state = State.Requested
        s.frames[frameId] = entry.topic
        s.subs[subId] = entry.topic
        s.socket.send(
            frame("subscribe", frameId) {
                putJsonObject("subscribe") {
                    put("id", subId)
                    val extensionToken = entry.extensionToken
                    val type = if (extensionToken == null) "pubsub" else "extension"
                    put("type", type)
                    putJsonObject(type) {
                        put("topic", entry.topic)
                        if (extensionToken != null) put("token", extensionToken)
                    }
                }
            },
        )
    }

    /** Under [lock]. */
    private fun refuse(entry: Entry, code: String) {
        entry.state = State.Refused
        entry.refusal = code
        log("Hermes topic ${topicKind(entry.topic)} refused ($code)")
        events.tryEmit(HermesEvent.Refused(entry.topic, code))
    }

    private fun subscribeResponse(s: Session, message: JsonObject) {
        val response = message.obj("subscribeResponse") ?: return
        synchronized(lock) {
            val topic = s.frames.remove(message.str("parentId") ?: return) ?: return
            val entry = entries[topic] ?: return
            if (response.str("result") == "ok") {
                entry.state = State.Active
                events.tryEmit(HermesEvent.Subscribed(topic))
            } else {
                entry.subId?.let { s.subs.remove(it) }
                entry.subId = null
                refuse(entry, response.str("errorCode")?.takeIf { it.length <= 16 } ?: "ERROR")
            }
        }
    }

    private fun notification(s: Session, message: JsonObject) {
        val n = message.obj("notification") ?: return
        val subId = n.obj("subscription")?.str("id") ?: return
        val topic = synchronized(lock) { s.subs[subId] } ?: return
        val raw = n.str("pubsub") ?: return
        val payload = runCatching { TwitchJson.parseToJsonElement(raw).jsonObject }.getOrNull() ?: return
        events.tryEmit(HermesEvent.Message(topic, payload.str("type").orEmpty(), payload))
    }

    private fun revocation(s: Session, message: JsonObject) {
        val subId = message.obj("subscriptionRevocation")?.obj("subscription")?.str("id") ?: return
        synchronized(lock) {
            val topic = s.subs.remove(subId) ?: return
            val entry = entries[topic] ?: return
            log("Hermes revoked ${topicKind(topic)}")
            if (entry.revoked) {
                refuse(entry, "REVOKED")
            } else {
                entry.revoked = true // once per connection, so a topic Twitch keeps revoking can't loop
                request(s, entry)
            }
        }
    }

    private fun frame(type: String, id: String = newId(), body: JsonObjectBuilder.() -> Unit): String =
        buildJsonObject {
            put("type", type)
            put("id", id)
            body()
            put("timestamp", Instant.now().toString())
        }.toString()

    companion object {
        private const val DEFAULT_KEEPALIVE_SECONDS = 15
        private const val GRACE_SECONDS = 5

        /** The topic without its channel/user ID, for logs ("polls.123" -> "polls"). */
        fun topicKind(topic: String): String = topic.substringBefore('.')
    }
}

/** The text at [key]; unlike the reader of the same name in Json.kt, a number or boolean isn't one. */
internal fun JsonObject.str(key: String): String? = (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull
