package app.ultraviolet.twitch

import app.ultraviolet.twitch.gql.GqlWhispers
import app.ultraviolet.twitch.gql.HistoryWhisper
import app.ultraviolet.twitch.gql.WhisperHistoryResult
import kotlinx.coroutines.test.runTest
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class GqlWhispersTest {
    private val server = MockWebServer()
    private var token: String? = "webtoken123"
    private lateinit var whispers: GqlWhispers

    @Before fun setUp() {
        server.start()
        whispers = GqlWhispers(OkHttpClient(), { token }, server.url("/gql").toString(), "webclient", "device")
    }

    @After fun tearDown() = server.close()

    private fun respond(body: String, code: Int = 200) = server.enqueue(MockResponse.Builder().code(code).body(body).build())

    private fun message(id: String, from: String, text: String, at: String, deleted: Boolean = false) =
        """{"cursor":"c-$id","node":{"id":"$id","sentAt":"$at","deletedAt":${if (deleted) "\"$at\"" else "null"},"from":{"id":"$from"},"content":{"content":"$text"}}}"""

    @Test
    fun `reads the conversations with their newest whispers, oldest first`() = runTest {
        respond(
            """{"data":{"currentUser":{"id":"100","whisperThreads":{"edges":[{"node":{"id":"100_200",
            "participants":[{"id":"100","login":"me","displayName":"Me"},{"id":"200","login":"pal","displayName":"Pal"}],
            "messages":{"pageInfo":{"hasNextPage":true},"edges":[
              ${message("m3", "100", "see you", "2026-12-01T10:02:00Z")},
              ${message("m2", "200", "gone", "2026-12-01T10:01:00Z", deleted = true)},
              ${message("m1", "200", "hi", "2026-12-01T10:00:00Z")}
            ]}}}]}}}}""",
        )
        val result = whispers.threads(count = 50, perThread = 20) as WhisperHistoryResult.Ok
        assertEquals("100", result.viewerId)
        val t = result.value.single()
        assertEquals("200", t.otherId)
        assertEquals("pal", t.otherLogin)
        assertEquals("Pal", t.otherName)
        assertEquals(listOf("m1", "m3"), t.whispers.map { it.id })
        assertEquals(HistoryWhisper("m1", "200", "hi", 1796119200000L), t.whispers.first())
        assertEquals("c-m1", t.olderCursor)

        val request = server.takeRequest()
        assertEquals("OAuth webtoken123", request.headers["Authorization"])
        assertEquals("webclient", request.headers["Client-ID"])
        val body = request.body!!.utf8()
        assertTrue(body, body.contains("whisperThreads") && body.contains("\"first\":50") && body.contains("\"messages\":20"))
        assertTrue(body, !body.contains("\"cursor\""))
    }

    @Test
    fun `no older cursor at the start of a conversation`() = runTest {
        respond(
            """{"data":{"currentUser":{"id":"100"},"whisperThread":{"messages":{"pageInfo":{"hasNextPage":false},"edges":[
              ${message("m1", "100", "first", "2026-12-01T10:00:00Z")}]}}}}""",
        )
        val page = (whispers.messages("100", "200", cursor = "abc") as WhisperHistoryResult.Ok).value
        assertEquals(listOf("first"), page.whispers.map { it.text })
        assertEquals(null, page.olderCursor)
        val body = server.takeRequest().body!!.utf8()
        assertTrue(body, body.contains("\"id\":\"100_200\"") && body.contains("\"cursor\":\"abc\""))
    }

    @Test
    fun `a conversation Twitch doesn't have is empty`() = runTest {
        respond("""{"data":{"currentUser":{"id":"100"},"whisperThread":null}}""")
        val page = (whispers.messages("100", "5") as WhisperHistoryResult.Ok).value
        assertTrue(page.whispers.isEmpty())
        assertEquals(null, page.olderCursor)
    }

    @Test
    fun `thread IDs put the smaller user ID first, as numbers`() {
        assertEquals("99_100", GqlWhispers.threadId("100", "99"))
        assertEquals("99_100", GqlWhispers.threadId("99", "100"))
    }

    @Test
    fun `an integrity refusal is retried with a grabbed token`() = runTest {
        val grab = FakeIntegrityGrab(null, integrityToken("grabbed"))
        whispers = GqlWhispers(OkHttpClient(), { token }, server.url("/gql").toString(), "webclient", "device", integrityGrab = grab)
        respond("""{"errors":[{"message":"failed integrity check","extensions":{"code":"IntegrityCheckFailed"}}],"data":null}""")
        respond("""{"data":{"currentUser":{"id":"100"},"whisperThread":null}}""")
        assertTrue(whispers.messages("100", "200", cursor = "x") is WhisperHistoryResult.Ok)
        assertEquals(null, server.takeRequest().headers["Client-Integrity"])
        assertEquals("grabbed", server.takeRequest().headers["Client-Integrity"])
    }

    @Test
    fun `an error is never read as an empty page`() = runTest {
        respond("""{"errors":[{"message":"service timeout"}],"data":{"currentUser":{"id":"100"},"whisperThread":null}}""")
        assertEquals(WhisperHistoryResult.Failed("service timeout"), whispers.messages("100", "200"))
    }

    @Test
    fun `a refused or missing web login`() = runTest {
        respond("""{"error":"Unauthorized","status":401}""", code = 401)
        assertEquals(WhisperHistoryResult.WebLoginRejected, whispers.threads())
        respond("""{"data":{"currentUser":null}}""")
        assertEquals(WhisperHistoryResult.WebLoginRejected, whispers.threads())
        token = null
        assertEquals(WhisperHistoryResult.NoWebLogin, whispers.threads())
        assertEquals(2, server.requestCount)
    }

    @Test
    fun `network failure does not throw`() = runTest {
        server.close()
        assertTrue(whispers.threads() is WhisperHistoryResult.Failed)
    }
}
