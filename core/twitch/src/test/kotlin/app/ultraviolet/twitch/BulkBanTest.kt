package app.ultraviolet.twitch

import app.ultraviolet.twitch.helix.HelixClient
import app.ultraviolet.twitch.moderation.BulkBan
import app.ultraviolet.twitch.moderation.ModError
import kotlinx.coroutines.test.runTest
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class BulkBanTest {
    private val server = MockWebServer()
    private lateinit var helix: HelixClient

    @Before fun setUp() {
        server.start()
        helix = HelixClient(OkHttpClient(), "client", Fixtures.FakeTokens(), server.url("/helix").toString())
    }

    @After fun tearDown() = server.close()

    @Test
    fun `waits out a rate limit, counts already-banned as done and reports protected users`() = runTest {
        val ok = """{"data":[{"user_id":"x","end_time":null}]}"""
        server.enqueue(MockResponse.Builder().body(ok).build()) // a
        server.enqueue(MockResponse.Builder().code(429).body("""{"status":429,"message":"Too Many Requests"}""").build()) // b, first try
        server.enqueue(MockResponse.Builder().body(ok).build()) // b, retry
        server.enqueue(MockResponse.Builder().code(400).body("""{"status":400,"message":"The user specified in the user_id field is already banned."}""").build()) // c
        server.enqueue(MockResponse.Builder().code(400).body("""{"status":400,"message":"The user specified in the user_id field may not be banned."}""").build()) // d

        val progress = mutableListOf<BulkBan.Progress>()
        val result = BulkBan(helix).run("chan", "me", listOf("a", "b", "c", "d"), "bot wave") { progress += it }

        assertEquals(listOf("a", "b", "c"), result.banned)
        assertTrue(result.failed["d"] is ModError.Protected)
        assertTrue(progress.any { it.waitingForRateLimit })
        assertEquals(BulkBan.Progress(4, 4, 1, false), progress.last())
        val bodies = (1..5).map { server.takeRequest().body!!.utf8() }
        assertEquals("""{"data":{"user_id":"b","reason":"bot wave"}}""", bodies[2])
    }
}
