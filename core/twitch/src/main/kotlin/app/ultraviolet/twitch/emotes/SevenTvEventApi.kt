package app.ultraviolet.twitch.emotes

import app.ultraviolet.twitch.TwitchJson
import app.ultraviolet.twitch.live.LiveConnection
import app.ultraviolet.twitch.live.Reconnector
import app.ultraviolet.twitch.live.TextSocket
import app.ultraviolet.twitch.live.str
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import okhttp3.OkHttpClient

/** A 7TV EventAPI subscription: an event type and its condition (sent as given). */
data class StvSubscription(val type: String, val condition: Map<String, String>) {
    companion object {
        /** Changes to one emote set (a channel's active set): emotes added, removed, renamed. */
        fun emoteSet(setId: String) = StvSubscription("emote_set.update", mapOf("object_id" to setId))

        /** A 7TV user's changes, e.g. the channel switching its active set. */
        fun user(stvUserId: String) = StvSubscription("user.update", mapOf("object_id" to stvUserId))

        /**
         * What 7TV sends about the people in a Twitch channel's chat (those whose 7TV extension announced their
         * presence there): their personal emote sets (`emote_set.*`), what they are entitled to (`entitlement.*`) and
         * the paints and badges those entitlements name (`cosmetic.*`).
         */
        fun channel(twitchChannelId: String): List<StvSubscription> {
            val c = mapOf("ctx" to "channel", "platform" to "TWITCH", "id" to twitchChannelId)
            return listOf(StvSubscription("emote_set.*", c), StvSubscription("entitlement.*", c), StvSubscription("cosmetic.*", c))
        }
    }
}

/** What the 7TV EventAPI says, parsed. */
sealed interface SevenTvEvent {
    /** Set [setId] changed: [added] emotes, [removed] emote IDs, [renamed] (emote with its new name). */
    data class EmoteSetChanged(
        val setId: String,
        val added: List<Emote>,
        val removed: List<String>,
        val renamed: List<Emote>,
        val actor: String?,
    ) : SevenTvEvent

    data class EmoteSetCreated(val setId: String, val name: String) : SevenTvEvent

    /** A 7TV user (with this Twitch ID) got ([granted]) or lost a [kind] ("EMOTE_SET", "PAINT", "BADGE") [refId]. */
    data class Entitlement(val granted: Boolean, val kind: String, val refId: String, val twitchUserId: String) : SevenTvEvent

    /** A paint or badge's definition (sent once per connection, before or after the entitlements naming it). */
    data class CosmeticCreated(val cosmetic: StvCosmetic) : SevenTvEvent

    /** 7TV user [stvUserId] switched its active emote set. */
    data class ActiveSetSwitched(val stvUserId: String, val oldSetId: String?, val newSetId: String) : SevenTvEvent
}

/**
 * 7TV's EventAPI (`wss://events.7tv.io/v3`, documented at github.com/SevenTV/EventAPI), one connection for the
 * whole app. Opcodes: server 0 Dispatch `{type, body}`, 1 Hello `{heartbeat_interval, session_id,
 * subscription_limit}`, 2 Heartbeat, 4 Reconnect, 5 Ack, 6 Error, 7 EndOfStream; client 35 Subscribe and 36
 * Unsubscribe `{type, condition}`. Checked against the live service from this project on 2026-11-25 (hello: 48 s
 * heartbeat, 500 subscriptions; channel-context dispatches for personal sets: `emote_set.create`, then
 * `emote_set.update` pushing its emotes, then `entitlement.create` kind EMOTE_SET with the user's connections; on
 * 2026-11-26 also `cosmetic.create` kind PAINT / BADGE and `entitlement.create` kind PAINT / BADGE).
 *
 * Subscriptions are reference-counted and sent again after every reconnect (no resume). Dispatches don't say which
 * subscription they belong to, so every collector sees every [SevenTvEvent] and picks what concerns it.
 */
class SevenTvEventApi(
    private val http: OkHttpClient,
    private val scope: CoroutineScope,
    private val log: (String) -> Unit = {},
    private val url: String = "wss://events.7tv.io/v3",
) : LiveConnection {
    private val lock = Any()
    private val refs = HashMap<StvSubscription, Int>()
    private var connection: Job? = null
    private var socket: TextSocket? = null
    private var ready = false
    private val reconnect = Reconnector.seconds()
    private val events = MutableSharedFlow<SevenTvEvent>(extraBufferCapacity = 512, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    /** [SevenTvEvent]s while collected; [subscriptions] are held for as long. */
    fun subscribe(subscriptions: List<StvSubscription>): Flow<SevenTvEvent> = channelFlow {
        launch(start = CoroutineStart.UNDISPATCHED) { events.collect { send(it) } }
        register(subscriptions)
        try {
            awaitCancellation()
        } finally {
            unregister(subscriptions)
        }
    }

    override fun reconnectNow() {
        reconnect.wakeNow()
    }

    override fun connectionLost() {
        synchronized(lock) { socket }?.close("Dropped by the app")
    }

    private fun register(subscriptions: List<StvSubscription>) = synchronized(lock) {
        for (s in subscriptions) {
            val n = (refs[s] ?: 0) + 1
            refs[s] = n
            if (n == 1 && ready) socket?.send(op(SUBSCRIBE, s))
        }
        if (connection?.isActive != true) connection = scope.launch { connectionLoop() }
    }

    private fun unregister(subscriptions: List<StvSubscription>) = synchronized(lock) {
        for (s in subscriptions) {
            val n = (refs[s] ?: continue) - 1
            if (n > 0) {
                refs[s] = n
                continue
            }
            refs.remove(s)
            if (ready) socket?.send(op(UNSUBSCRIBE, s))
        }
        if (refs.isEmpty()) {
            connection?.cancel()
            connection = null
            socket?.close()
            socket = null
            ready = false
        }
    }

    private suspend fun connectionLoop() {
        while (currentCoroutineContext().isActive) {
            val s = TextSocket.open(http, url)
            val own = currentCoroutineContext()
            synchronized(lock) {
                if (!own.isActive) return@synchronized // stopped meanwhile: another loop's may be there already
                socket = s
                ready = false
            }
            val reason = try {
                read(s, onHello = reconnect::connected)
            } catch (e: TimeoutCancellationException) {
                "No heartbeat"
            } catch (e: CancellationException) {
                s.close()
                throw e
            } catch (e: Exception) {
                e.javaClass.simpleName
            }
            s.close()
            synchronized(lock) {
                if (socket === s) {
                    socket = null
                    ready = false
                }
            }
            val wait = if (reason == RECONNECT) 0 else reconnect.nextWaitSeconds()
            log("7TV EventAPI disconnected ($reason); retrying in $wait s")
            reconnect.pauseSeconds(wait)
        }
    }

    /** Reads until the socket ends; returns why. */
    private suspend fun read(s: TextSocket, onHello: () -> Unit): String {
        var heartbeatMs = DEFAULT_HEARTBEAT_MS
        while (true) {
            val text = withTimeout(heartbeatMs * 3) { s.incoming.receiveCatching() }.getOrNull()
                ?: return s.closeReason ?: "Connection closed"
            val message = runCatching { TwitchJson.parseToJsonElement(text).jsonObject }.getOrNull() ?: continue
            val d = message["d"] as? JsonObject
            when ((message["op"] as? JsonPrimitive)?.intOrNull) {
                HELLO -> {
                    heartbeatMs = d?.long("heartbeat_interval")?.takeIf { it in 5_000..300_000 } ?: DEFAULT_HEARTBEAT_MS
                    onHello()
                    synchronized(lock) {
                        if (socket !== s) return@synchronized
                        ready = true
                        refs.keys.forEach { s.send(op(SUBSCRIBE, it)) }
                    }
                }
                DISPATCH -> d?.let { parseDispatch(it) }?.forEach { events.tryEmit(it) }
                RECONNECT_OP -> return RECONNECT
                END_OF_STREAM -> return "End of stream (${d?.long("code") ?: "?"})"
                ERROR -> log("7TV EventAPI error: ${d?.str("message")?.take(80) ?: "?"}")
                else -> Unit // heartbeat, ack
            }
        }
    }

    private fun op(code: Int, s: StvSubscription): String = buildJsonObject {
        put("op", code)
        putJsonObject("d") {
            put("type", s.type)
            putJsonObject("condition") { s.condition.forEach { (k, v) -> put(k, v) } }
        }
    }.toString()

    companion object {
        private const val DISPATCH = 0
        private const val HELLO = 1
        private const val RECONNECT_OP = 4
        private const val ERROR = 6
        private const val END_OF_STREAM = 7
        private const val SUBSCRIBE = 35
        private const val UNSUBSCRIBE = 36
        private const val DEFAULT_HEARTBEAT_MS = 45_000L
        private const val RECONNECT = "Reconnect requested"

        /** One dispatch's `d` (`{type, body}`) as events; empty for what the app doesn't use. */
        fun parseDispatch(d: JsonObject): List<SevenTvEvent> {
            val body = d["body"] as? JsonObject ?: return emptyList()
            return when (d.str("type")) {
                "emote_set.update" -> listOfNotNull(emoteSetUpdate(body))
                "emote_set.create" -> {
                    val obj = body["object"] as? JsonObject
                    val id = body.str("id") ?: obj?.str("id")
                    if (id == null) emptyList() else listOf(SevenTvEvent.EmoteSetCreated(id, obj?.str("name").orEmpty()))
                }
                "entitlement.create", "entitlement.delete" -> listOfNotNull(entitlement(body, d.str("type") == "entitlement.create"))
                "cosmetic.create" -> listOfNotNull((body["object"] as? JsonObject)?.let(SevenTvCosmetics::parse)?.let(SevenTvEvent::CosmeticCreated))
                "user.update" -> userUpdate(body)
                else -> emptyList()
            }
        }

        private fun emoteSetUpdate(body: JsonObject): SevenTvEvent? {
            val setId = body.str("id") ?: return null
            fun changes(key: String) = (body[key] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }.filter { it.str("key") == "emotes" }
            val added = changes("pushed").mapNotNull { it["value"]?.let(SevenTvEmotes::activeEmote) }
            val removed = changes("pulled").mapNotNull { (it["old_value"] as? JsonObject)?.str("id") }
            // A rename keeps the emote's ID; only an entry whose name actually changed counts.
            val renamed = changes("updated").mapNotNull { u ->
                val old = (u["old_value"] as? JsonObject)?.str("name")
                val new = u["value"]?.let(SevenTvEmotes::activeEmote) ?: return@mapNotNull null
                new.takeIf { old != null && old != it.name }
            }
            if (added.isEmpty() && removed.isEmpty() && renamed.isEmpty()) return null
            val actor = (body["actor"] as? JsonObject)?.str("display_name")
            return SevenTvEvent.EmoteSetChanged(setId, added, removed, renamed, actor)
        }

        private fun entitlement(body: JsonObject, granted: Boolean): SevenTvEvent? {
            val obj = body["object"] as? JsonObject ?: return null
            val kind = obj.str("kind") ?: return null
            val ref = obj.str("ref_id") ?: return null
            val connections = ((obj["user"] as? JsonObject)?.get("connections") as? JsonArray).orEmpty()
            val twitch = connections.mapNotNull { it as? JsonObject }.firstOrNull { it.str("platform") == "TWITCH" }?.str("id") ?: return null
            return SevenTvEvent.Entitlement(granted, kind, ref, twitch)
        }

        /** `updated: [{key: "connections", value: [{key: "emote_set", old_value: {id}, value: {id}}]}]` (Chatterino, FFZ). */
        private fun userUpdate(body: JsonObject): List<SevenTvEvent> {
            val userId = body.str("id") ?: return emptyList()
            return (body["updated"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }
                .filter { it.str("key") == "connections" }
                .flatMap { (it["value"] as? JsonArray).orEmpty().mapNotNull { v -> v as? JsonObject } }
                .filter { it.str("key") == "emote_set" }
                .mapNotNull { v ->
                    val newId = (v["value"] as? JsonObject)?.str("id") ?: return@mapNotNull null
                    SevenTvEvent.ActiveSetSwitched(userId, (v["old_value"] as? JsonObject)?.str("id"), newId)
                }
        }

        private fun JsonObject.long(key: String): Long? = (this[key] as? JsonPrimitive)?.longOrNull
    }
}
