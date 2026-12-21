package app.ultraviolet.twitch

import app.ultraviolet.twitch.gql.GqlTagStreams
import kotlinx.coroutines.test.runTest
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test

class GqlTagStreamsTest {
    private val server = MockWebServer()
    private lateinit var gql: GqlTagStreams

    @Before fun setUp() {
        server.start()
        gql = GqlTagStreams(OkHttpClient(), server.url("/gql").toString(), "webclient")
    }

    @After fun tearDown() = server.close()

    private fun respond(body: String, code: Int = 200) = server.enqueue(MockResponse.Builder().code(code).body(body).build())

    // Shortened from what gql.twitch.tv answered on 2026-11-26 for the tag "speedrun".
    private val answer = """
        {"data":{"streams":{"edges":[
          {"node":{"id":"316370748393","createdAt":"2026-11-25T16:30:14Z","viewersCount":2840,
            "previewImageURL":"https://static-cdn.jtvnw.net/previews-ttv/live_user_darkviperau-{width}x{height}.jpg",
            "freeformTags":[{"name":"English"},{"name":"Speedrun"}],
            "broadcaster":{"id":"57519051","login":"darkviperau","displayName":"DarkViperAU",
              "broadcastSettings":{"title":"Second Playthrough","language":"EN"}},
            "game":{"id":"1867279146","displayName":"Grand Theft Auto VI"}}},
          {"node":{"id":"1","viewersCount":5,"broadcaster":null}},
          {"node":{"id":"322422981721","createdAt":"2026-11-25T20:58:07Z","viewersCount":2730,
            "previewImageURL":"https://static-cdn.jtvnw.net/previews-ttv/live_user_feinberg-440x248.jpg",
            "freeformTags":[{"name":"Speedrun"}],
            "broadcaster":{"id":"38871579","login":"feinberg","displayName":"Feinberg","broadcastSettings":null},
            "game":null}}
        ],"pageInfo":{"hasNextPage":true}}},"extensions":{"durationMilliseconds":55}}
    """.trimIndent()

    @Test
    fun `reads streams with their tags`() = runTest {
        respond(answer)
        val page = gql.streams(" speedrun ")
        assertEquals(listOf("darkviperau", "feinberg"), page.streams.map { it.userLogin })
        val first = page.streams.first()
        assertEquals("57519051", first.userId)
        assertEquals("DarkViperAU", first.userName)
        assertEquals("Second Playthrough", first.title)
        assertEquals("Grand Theft Auto VI", first.gameName)
        assertEquals(2840, first.viewerCount)
        assertEquals("en", first.language)
        assertEquals(listOf("English", "Speedrun"), first.tags)
        assertTrue(first.thumbnail(320, 180).endsWith("live_user_darkviperau-320x180.jpg"))
        // Twitch's fixed-size preview URL becomes a template too.
        assertTrue(page.streams[1].thumbnailUrl.endsWith("-{width}x{height}.jpg"))
        assertEquals("", page.streams[1].gameName)
        assertTrue(page.more)

        val request = server.takeRequest()
        assertEquals("webclient", request.headers["Client-ID"])
        assertEquals(null, request.headers["Authorization"])
        val body = request.body!!.utf8()
        assertTrue(body, body.contains("freeformTags") && body.contains("\"tags\":[\"speedrun\"]") && body.contains("\"first\":30"))
        assertFalse(body, body.contains("after"))
    }

    @Test
    fun `a stream listed twice is kept once`() {
        val node = """{"node":{"id":"7","viewersCount":5,"broadcaster":{"id":"1","login":"one","displayName":"One"}}}"""
        val page = GqlTagStreams.parse("""{"data":{"streams":{"edges":[$node,$node],"pageInfo":{"hasNextPage":false}}}}""")
        assertEquals(listOf("7"), page.streams.map { it.id })
    }

    @Test
    fun `unknown tag is an empty list`() = runTest {
        respond("""{"data":{"streams":{"edges":[],"pageInfo":{"hasNextPage":false}}}}""")
        val page = gql.streams("zzqqxx")
        assertTrue(page.streams.isEmpty())
        assertFalse(page.more)
    }

    @Test
    fun `refusals throw so callers can fall back`() = runTest {
        // What a second page (with a cursor) got on 2026-11-26.
        respond("""{"errors":[{"message":"failed integrity check","extensions":{"code":"IntegrityCheckFailed"}}],"data":{"streams":null}}""")
        try {
            gql.streams("speedrun")
            fail("expected an exception")
        } catch (e: TwitchApiException) {
            // expected
        }
        respond("busy", code = 503)
        try {
            gql.streams("speedrun")
            fail("expected an exception")
        } catch (e: TwitchApiException) {
            assertEquals(503, e.status)
        }
    }
}
