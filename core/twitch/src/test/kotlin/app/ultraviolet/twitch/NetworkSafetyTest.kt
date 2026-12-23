package app.ultraviolet.twitch

import app.ultraviolet.twitch.auth.DeviceCode
import app.ultraviolet.twitch.auth.TokenSet
import app.ultraviolet.twitch.chat.AnonymousChat
import app.ultraviolet.twitch.chat.ChatLogArchive
import app.ultraviolet.twitch.chat.IrcActionSender
import app.ultraviolet.twitch.obs.ObsClient
import app.ultraviolet.twitch.obs.ObsConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.ConnectionSpec
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.ServerSocket
import java.time.LocalDate
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/** What must not get out: commands smuggled into chat lines, anything unencrypted, secrets in log text. */
class NetworkSafetyTest {
    private val server = MockWebServer()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** As the app's own client: no unencrypted connections. */
    private val tlsOnly = OkHttpClient.Builder().connectionSpecs(listOf(ConnectionSpec.MODERN_TLS)).build()

    @After fun stop() {
        scope.cancel()
        server.close()
    }

    /** A chat server that takes any login and join; what it was sent, line by line. */
    private fun chatServer(): LinkedBlockingQueue<String> {
        val sent = LinkedBlockingQueue<String>()
        server.enqueue(
            MockResponse.Builder().webSocketUpgrade(object : WebSocketListener() {
                override fun onMessage(webSocket: WebSocket, text: String) {
                    text.split("\r\n").forEach(sent::add)
                    when {
                        text.startsWith("NICK ") -> webSocket.send(":tmi.twitch.tv 001 me :Welcome, GLHF!")
                        text.startsWith("JOIN ") -> webSocket.send("@room-id=1 :tmi.twitch.tv ROOMSTATE ${text.removePrefix("JOIN ")}")
                        "PRIVMSG" in text -> webSocket.send(":tmi.twitch.tv USERSTATE #foo")
                    }
                }

                override fun onOpen(webSocket: WebSocket, response: Response) = Unit
            }).build(),
        )
        server.start()
        return sent
    }

    private fun wsUrl() = server.url("/").toString().replace("http", "ws")

    @Test fun `a me message goes out as one command, as a reply`() = runBlocking {
        val sent = chatServer()
        val result = IrcActionSender(OkHttpClient(), wsUrl())
            .send("tok", "Me", "Foo", "waves\r\nPRIVMSG #bar :hi", replyParentId = "b34ccfc7-4977-403a-8a94-33c6bac34fb8")
        assertEquals(IrcActionSender.Result.Sent, result)
        val lines = generateSequence { sent.poll(200, TimeUnit.MILLISECONDS) }.toList()
        assertEquals(
            listOf("@reply-parent-msg-id=b34ccfc7-4977-403a-8a94-33c6bac34fb8 PRIVMSG #foo :\u0001ACTION waves  PRIVMSG #bar :hi\u0001"),
            lines.filter { "PRIVMSG" in it },
        )
    }

    @Test fun `a name or message ID with a command in it never reaches the chat server`() = runBlocking {
        server.start()
        val irc = IrcActionSender(OkHttpClient(), wsUrl())
        assertTrue(irc.send("tok", "me", "foo\r\nPRIVMSG #bar :hi", "waves") is IrcActionSender.Result.Failed)
        assertTrue(irc.send("tok", "me", "foo,#bar", "waves") is IrcActionSender.Result.Failed)
        // From a chat log service, which can put any ID on a message.
        assertTrue(irc.send("tok", "me", "foo", "waves", replyParentId = "1 PRIVMSG #bar :hi\r\n") is IrcActionSender.Result.Failed)

        val chat = AnonymousChat(OkHttpClient(), wsUrl(), scope = scope)
        assertNull(withTimeoutOrNull(300) { chat.events("foo\r\nJOIN #bar").first() })
        assertEquals(emptySet<String>(), chat.joined)
        assertEquals(0, server.requestCount)
    }

    @Test fun `a TLS only client doesn't speak plain HTTP`() {
        server.start()
        assertThrows(IOException::class.java) { tlsOnly.newCall(Request.Builder().url(server.url("/")).build()).execute() }
        assertEquals(0, server.requestCount)
    }

    @Test fun `OBS and a chat log service entered with http still work with it`() = runBlocking {
        server.enqueue(MockResponse.Builder().body("""{"availableLogs":[{"year":"2026","month":"12","day":"14"}]}""").build())
        server.enqueue(MockResponse.Builder().webSocketUpgrade(object : WebSocketListener() {}).build())
        server.start()
        assertEquals(listOf(LocalDate.of(2026, 12, 14)), ChatLogArchive(tlsOnly).days(server.url("/").toString(), "foo"))
        assertEquals("/list", server.takeRequest().url.encodedPath)
        val obs = ObsClient(tlsOnly, scope)
        obs.connect(ObsConfig(server.hostName, server.port))
        assertNotNull("OBS was never reached", server.takeRequest(10, TimeUnit.SECONDS))
        obs.disconnect()
    }

    @Test fun `it still reaches Twitch through an HTTP proxy, inside a tunnel`() {
        val asked = LinkedBlockingQueue<String>()
        ServerSocket(0).use { proxy ->
            thread(isDaemon = true) { runCatching { proxy.accept().use { asked.add(it.getInputStream().bufferedReader().readLine()) } } }
            val http = tlsOnly.newBuilder().proxy(Proxy(Proxy.Type.HTTP, InetSocketAddress("127.0.0.1", proxy.localPort))).build()
            runCatching { http.newCall(Request.Builder().url("https://gql.twitch.tv/gql").build()).execute().close() }
            assertEquals("CONNECT gql.twitch.tv:443 HTTP/1.1", asked.poll(5, TimeUnit.SECONDS))
        }
    }

    @Test fun `logins and passwords stay out of log text`() {
        val texts = listOf(
            TokenSet("acc3ss", "r3fresh", 1L, listOf("chat:read")).toString(),
            DeviceCode("d3vice", "US3R", "https://www.twitch.tv/activate?device-code=US3R", 1800, 5).toString(),
            ObsClient.State.Connecting(ObsConfig("192.168.1.5", 4455, "s3cret")).toString(),
        )
        for (secret in listOf("acc3ss", "r3fresh", "d3vice", "US3R", "s3cret")) {
            assertFalse("$secret in $texts", texts.any { secret in it })
        }
    }
}
