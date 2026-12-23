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
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

/** A BTTV user's personal emotes, announced in [channelId] (Twitch IDs). An empty list: they have none (any more). */
data class BttvPersonal(val twitchUserId: String, val channelId: String, val emotes: List<Emote>)

/**
 * BetterTTV's WebSocket (`wss://sockets.betterttv.net/ws`, documented at betterttv.com/developers/api#websocket),
 * read only for personal emotes: after `join_channel` (`{name, data: {name: "twitch:<id>"}}`) the server sends
 * `lookup_user` for everyone whose BTTV extension announces itself in that channel (when they join it and when they
 * chat), with `emotes` = their personal emotes. Joins don't survive a reconnect, so they're sent again. The app
 * never sends `broadcast_me` (it would announce the user's own BTTV features, which needs nothing from the app).
 *
 * Checked live from the container on 2026-11-26: `lookup_user` events with personal emotes arrived for a big
 * channel within a few minutes (fixture `live/bttv-lookup-user.json`).
 */
class BttvSocket(
    http: OkHttpClient,
    private val scope: CoroutineScope,
    private val parse: (JsonArray) -> List<Emote>,
    private val log: (String) -> Unit = {},
    private val url: String = "wss://sockets.betterttv.net/ws",
) : LiveConnection {
    // The server pings us; our own pings find a dead connection (network change) within a minute.
    private val http = http.newBuilder().pingInterval(30, TimeUnit.SECONDS).build()
    private val lock = Any()
    private val refs = HashMap<String, Int>()
    private var connection: Job? = null
    private var socket: TextSocket? = null
    private val reconnect = Reconnector.seconds()
    private val events = MutableSharedFlow<BttvPersonal>(extraBufferCapacity = 256, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    /** Personal emote announcements in any joined channel while collected; [twitchChannelId] is joined for as long. */
    fun join(twitchChannelId: String): Flow<BttvPersonal> = channelFlow {
        launch(start = CoroutineStart.UNDISPATCHED) { events.collect { send(it) } }
        register(twitchChannelId)
        try {
            awaitCancellation()
        } finally {
            unregister(twitchChannelId)
        }
    }

    override fun reconnectNow() {
        reconnect.wakeNow()
    }

    override fun connectionLost() {
        synchronized(lock) { socket }?.close("Dropped by the app")
    }

    private fun register(id: String) = synchronized(lock) {
        val n = (refs[id] ?: 0) + 1
        refs[id] = n
        if (n == 1) socket?.send(message("join_channel", id))
        if (connection?.isActive != true) connection = scope.launch { connectionLoop() }
    }

    private fun unregister(id: String) = synchronized(lock) {
        val n = (refs[id] ?: return@synchronized) - 1
        if (n > 0) {
            refs[id] = n
            return@synchronized
        }
        refs.remove(id)
        socket?.send(message("part_channel", id))
        if (refs.isEmpty()) {
            connection?.cancel()
            connection = null
            socket?.close()
            socket = null
        }
    }

    private suspend fun connectionLoop() {
        while (currentCoroutineContext().isActive) {
            val s = TextSocket.open(http, url)
            val own = currentCoroutineContext()
            synchronized(lock) {
                if (!own.isActive) return@synchronized // stopped meanwhile: another loop's may be there already
                socket = s
                refs.keys.forEach { s.send(message("join_channel", it)) } // queued by OkHttp until open
            }
            var received = false
            val reason = try {
                while (true) {
                    val text = s.incoming.receiveCatching().getOrNull() ?: break
                    if (!received) {
                        received = true
                        reconnect.connected()
                    }
                    parseMessage(text, parse)?.let { events.tryEmit(it) }
                }
                s.closeReason ?: "Connection closed"
            } catch (e: CancellationException) {
                s.close()
                throw e
            }
            s.close()
            synchronized(lock) { if (socket === s) socket = null }
            val wait = reconnect.nextWaitSeconds()
            log("BTTV socket disconnected ($reason); retrying in $wait s")
            reconnect.pauseSeconds(wait)
        }
    }

    companion object {
        private fun message(name: String, channelId: String) = buildJsonObject {
            put("name", name)
            putJsonObject("data") { put("name", "twitch:$channelId") }
        }.toString()

        /** A `lookup_user` frame as [BttvPersonal] (Twitch users only); null for anything else. */
        fun parseMessage(text: String, parse: (JsonArray) -> List<Emote>): BttvPersonal? {
            val root = runCatching { TwitchJson.parseToJsonElement(text).jsonObject }.getOrNull() ?: return null
            if (root.str("name") != "lookup_user") return null
            val data = root["data"] as? JsonObject ?: return null
            val channel = data.str("channel")?.takeIf { it.startsWith("twitch:") }?.removePrefix("twitch:") ?: return null
            val user = data.str("providerId")?.takeIf { it.isNotBlank() } ?: return null
            val emotes = (data["emotes"] as? JsonArray)?.let { runCatching { parse(it) }.getOrNull() }.orEmpty()
            return BttvPersonal(user, channel, emotes)
        }

    }
}
