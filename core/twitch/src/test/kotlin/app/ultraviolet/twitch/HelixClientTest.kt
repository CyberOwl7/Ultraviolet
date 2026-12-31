package app.ultraviolet.twitch

import app.ultraviolet.twitch.helix.HelixClient
import app.ultraviolet.twitch.helix.HelixPage
import app.ultraviolet.twitch.helix.allPages
import app.ultraviolet.twitch.helix.sendAnnouncement
import app.ultraviolet.twitch.helix.sendWhisper
import kotlinx.coroutines.test.runTest
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.SocketEffect
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.IOException
import java.net.InetAddress

class HelixClientTest {
    private val server = MockWebServer()
    private val tokens = Fixtures.FakeTokens()
    private lateinit var helix: HelixClient

    @Before fun setUp() {
        server.start()
        helix = HelixClient(OkHttpClient(), "client", tokens, server.url("/helix").toString())
    }

    @After fun tearDown() = server.close()

    @Test
    fun `refreshes the token once after a 401 and retries`() = runTest {
        server.enqueue(MockResponse.Builder().code(401).body("""{"error":"Unauthorized","status":401,"message":"Invalid OAuth token"}""").build())
        server.enqueue(MockResponse.Builder().code(200).body(
            """{"data":[{"id":"1","login":"me","display_name":"Me","extra":"ignored"}]}""",
        ).build())

        val users = helix.getUsers()
        assertEquals("Me", users.single().displayName)
        assertEquals(1, tokens.refreshCalls)
        assertEquals("Bearer token-1", server.takeRequest().headers["Authorization"])
        val retry = server.takeRequest()
        assertEquals("Bearer token-2", retry.headers["Authorization"])
        assertEquals("client", retry.headers["Client-Id"])
    }

    @Test
    fun `follows pages of followed streams`() = runTest {
        server.enqueue(MockResponse.Builder().body(
            """{"data":[{"id":"a","user_id":"1","user_login":"one","user_name":"One","viewer_count":5}],"pagination":{"cursor":"c1"}}""",
        ).build())
        server.enqueue(MockResponse.Builder().body(
            """{"data":[{"id":"b","user_id":"2","user_login":"two","user_name":"Two"}],"pagination":{}}""",
        ).build())

        val streams = helix.getAllFollowedStreams("me")
        assertEquals(listOf("one", "two"), streams.map { it.userLogin })
        server.takeRequest()
        assertTrue(server.takeRequest().url.toString().contains("after=c1"))
    }

    @Test
    fun `a stream two pages have in common is listed once`() = runTest {
        fun stream(id: String) = """{"id":"$id","user_id":"$id","user_login":"$id","user_name":"$id"}"""
        server.enqueue(MockResponse.Builder().body("""{"data":[${stream("a")},${stream("b")}],"pagination":{"cursor":"c1"}}""").build())
        server.enqueue(MockResponse.Builder().body("""{"data":[${stream("b")},${stream("c")}],"pagination":{}}""").build())
        assertEquals(listOf("a", "b", "c"), helix.getAllFollowedStreams("me").map { it.id })
    }

    @Test
    fun `pages that only repeat come to an end`() = runTest {
        var asked = 0
        val all = allPages(max = 10, key = { it: String -> it }) {
            asked++
            HelixPage(listOf("a", "b"), HelixPage.Pagination("again"))
        }
        assertEquals(listOf("a", "b"), all)
        assertEquals(5, asked)
    }

    @Test
    fun `sends a chat message as JSON`() = runTest {
        server.enqueue(MockResponse.Builder().body("""{"data":[{"message_id":"x","is_sent":true}]}""").build())
        val sent = helix.sendChatMessage("chan", "me", "hello", replyParentMessageId = "p")
        assertTrue(sent.isSent)
        val body = server.takeRequest().body!!.utf8()
        assertTrue(body, body.contains("\"broadcaster_id\":\"chan\"") && body.contains("\"reply_parent_message_id\":\"p\""))
    }

    @Test
    fun `never sends a message twice by itself when the connection breaks off`() = runTest {
        // Two addresses, as Twitch has: OkHttp goes on to the next one when a connection fails.
        val home = InetAddress.getByName("127.0.0.1")
        val http = OkHttpClient.Builder().dns { listOf(home, home) }.build()
        val client = HelixClient(http, "client", tokens, "http://twitch.test:${server.port}/helix")
        val sends = listOf<suspend () -> Unit>(
            { client.sendChatMessage("chan", "me", "hello") },
            { client.sendWhisper("me", "you", "hello") },
            { client.sendAnnouncement("chan", "me", "hello") },
        )
        for (send in sends) {
            val before = server.requestCount
            repeat(2) { server.enqueue(MockResponse.Builder().onResponseStart(SocketEffect.ShutdownConnection).build()) }
            assertTrue(runCatching { send() }.exceptionOrNull() is IOException)
            assertEquals(1, server.requestCount - before)
        }
    }
}
