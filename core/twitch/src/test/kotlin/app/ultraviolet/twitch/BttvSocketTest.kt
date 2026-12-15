package app.ultraviolet.twitch

import app.ultraviolet.twitch.emotes.BttvEmotes
import app.ultraviolet.twitch.emotes.BttvSocket
import app.ultraviolet.twitch.emotes.EmoteProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/** BetterTTV's documented WebSocket: personal emotes from `lookup_user`, joins after reconnects (chat-cosmetics). */
class BttvSocketTest {
    private val server = MockWebServer()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val parse = BttvEmotes(OkHttpClient())::parseEmotes

    @After fun tearDown() {
        scope.cancel()
        server.close()
    }

    private fun fixture(name: String): String =
        javaClass.getResourceAsStream("/live/$name")?.use { it.readBytes().decodeToString() } ?: error("No fixture $name")

    @Test fun `captured lookup_user parses into personal emotes`() {
        val p = BttvSocket.parseMessage(fixture("bttv-lookup-user.json"), parse)!!
        assertEquals("23456789", p.twitchUserId)
        assertEquals("207813352", p.channelId)
        assertEquals(listOf("BlastOff", "hasCinema", "Ffff"), p.emotes.map { it.name })
        assertTrue(p.emotes.all { it.provider == EmoteProvider.Bttv })
        assertTrue(p.emotes[0].animated)
        assertEquals("Viewer_B", p.emotes[0].creator)
        assertEquals("https://cdn.betterttv.net/emote/66fd9ac91ccc7373296d2a30/1x.webp", p.emotes[0].urls[0])
        // Documented example without emotes, other messages, other platforms.
        val none = BttvSocket.parseMessage(
            """{"name":"lookup_user","data":{"name":"x","providerId":"1","channel":"twitch:2","pro":true,"emotes":[]}}""", parse,
        )!!
        assertTrue(none.emotes.isEmpty())
        assertNull(BttvSocket.parseMessage("""{"name":"emote_create","data":{}}""", parse))
        assertNull(BttvSocket.parseMessage("""{"name":"lookup_user","data":{"providerId":"1","channel":"youtube:2","emotes":[]}}""", parse))
        assertNull(BttvSocket.parseMessage("not json", parse))
    }

    @Test fun `joins, rejoins after a drop and parts`() = runBlocking {
        val received = LinkedBlockingQueue<String>()
        val sockets = LinkedBlockingQueue<WebSocket>()
        repeat(2) {
            server.enqueue(
                MockResponse.Builder().webSocketUpgrade(object : WebSocketListener() {
                    override fun onOpen(webSocket: WebSocket, response: Response) {
                        sockets += webSocket
                    }

                    override fun onMessage(webSocket: WebSocket, text: String) {
                        received += text
                    }
                }).build(),
            )
        }
        server.start()
        val socket = BttvSocket(OkHttpClient(), scope, parse, url = server.url("/ws").toString().replace("http", "ws"))
        val hold = scope.launch { socket.join("42").collect {} } // keeps the room (and the socket) joined
        val first = scope.async { socket.join("42").first() }
        fun next() = TwitchJson.parseToJsonElement(received.poll(15, TimeUnit.SECONDS) ?: error("nothing sent")).jsonObject
        fun nameOf(m: kotlinx.serialization.json.JsonObject) = m["name"]!!.jsonPrimitive.content
        fun channelOf(m: kotlinx.serialization.json.JsonObject) = m["data"]!!.jsonObject["name"]!!.jsonPrimitive.content
        val join = next()
        assertEquals("join_channel", nameOf(join))
        assertEquals("twitch:42", channelOf(join))

        sockets.take().close(1001, "restart")
        socket.reconnectNow()
        val again = next()
        assertEquals("join_channel", nameOf(again))
        sockets.take().send(fixture("bttv-lookup-user.json"))
        assertEquals("23456789", withTimeout(10_000) { first.await() }.twitchUserId)

        // A second room on the same socket, then leaving it.
        val second = scope.async { socket.join("43").first() }
        assertEquals("twitch:43", channelOf(next()))
        second.cancel()
        val part = next()
        assertEquals("part_channel", nameOf(part))
        assertEquals("twitch:43", channelOf(part))
        hold.cancel()
    }
}
