package app.ultraviolet.twitch

import app.ultraviolet.twitch.gql.FollowResult
import app.ultraviolet.twitch.gql.GqlFollows
import app.ultraviolet.twitch.gql.IntegrityToken
import kotlinx.coroutines.test.runTest
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class GqlFollowsTest {
    private val server = MockWebServer()
    private var token: String? = "webtoken123"
    private lateinit var follows: GqlFollows

    @Before fun setUp() {
        server.start()
        follows = GqlFollows(OkHttpClient(), { token }, server.url("/gql").toString(), "webclient", "device")
    }

    @After fun tearDown() = server.close()

    private fun respond(body: String, code: Int = 200) = server.enqueue(MockResponse.Builder().code(code).body(body).build())

    @Test
    fun `sends the mutation with the web login`() = runTest {
        respond("""{"data":{"followUser":{"follow":{"followedAt":"2026-11-25T10:00:00Z"},"error":null}}}""")
        assertEquals(FollowResult.Success, follows.follow("12826"))
        val request = server.takeRequest()
        assertEquals("OAuth webtoken123", request.headers["Authorization"])
        assertEquals("webclient", request.headers["Client-ID"])
        val body = request.body!!.utf8()
        assertTrue(body, body.contains("followUser") && body.contains("\"targetID\":\"12826\"") && body.contains("\"disableNotifications\":true"))
    }

    @Test
    fun `a copied integrity token goes along with the headers it is bound to`() = runTest {
        val copied = IntegrityToken("v4.public.abc", "pageclient", "pagedevice", "PageAgent/1", expiresAt = null)
        follows = GqlFollows(OkHttpClient(), { token }, server.url("/gql").toString(), "webclient", "device", integrity = { copied })
        respond("""{"data":{"followUser":{"follow":{"followedAt":"2026-11-25T10:00:00Z"},"error":null}}}""")
        assertEquals(FollowResult.Success, follows.follow("1"))
        val request = server.takeRequest()
        assertEquals("v4.public.abc", request.headers["Client-Integrity"])
        assertEquals("pageclient", request.headers["Client-ID"])
        assertEquals("pagedevice", request.headers["X-Device-Id"])
        assertEquals("PageAgent/1", request.headers["User-Agent"])
    }

    @Test
    fun `an integrity refusal is sent once more with a token grabbed from Twitch's front page`() = runTest {
        val grab = FakeIntegrityGrab(null, integrityToken("grabbed"))
        follows = GqlFollows(OkHttpClient(), { token }, server.url("/gql").toString(), "webclient", "device", integrityGrab = grab)
        respond(INTEGRITY_REFUSAL)
        respond("""{"data":{"followUser":{"follow":{"followedAt":"2026-11-25T10:00:00Z"},"error":null}}}""")
        assertEquals(FollowResult.Success, follows.follow("1"))
        assertEquals(listOf<Pair<String?, Boolean>>(null to true), grab.grabs)
        assertEquals(null, server.takeRequest().headers["Client-Integrity"])
        val retry = server.takeRequest().headers
        assertEquals("grabbed", retry["Client-Integrity"])
        assertEquals("pageclient", retry["Client-ID"])
    }

    @Test
    fun `with the automatic grab off an integrity refusal is reported without a grab`() = runTest {
        val grab = FakeIntegrityGrab(integrityToken("cached"), integrityToken("unused"), enabled = false)
        follows = GqlFollows(OkHttpClient(), { token }, server.url("/gql").toString(), "webclient", "device", integrityGrab = grab)
        respond(INTEGRITY_REFUSAL)
        assertEquals(FollowResult.NeedsIntegrity, follows.unfollow("1"))
        assertTrue(grab.grabs.isEmpty())
        assertEquals(null, server.takeRequest().headers["Client-Integrity"])
        assertEquals(1, server.requestCount)
    }

    @Test
    fun `without a copied token no integrity header is sent`() = runTest {
        respond("""{"data":{"followUser":{"follow":{"followedAt":"2026-11-25T10:00:00Z"},"error":null}}}""")
        follows.follow("1")
        val request = server.takeRequest()
        assertEquals(null, request.headers["Client-Integrity"])
        assertEquals("device", request.headers["X-Device-Id"])
    }

    @Test
    fun `integrity check failure is recognised`() = runTest {
        // What gql.twitch.tv answered on 2026-11-25.
        respond("""{"errors":[{"message":"failed integrity check","path":["followUser"],"extensions":{"code":"IntegrityCheckFailed"}}],"data":{"followUser":null},"extensions":{"challenge":{"type":"integrity"}}}""")
        assertEquals(FollowResult.NeedsIntegrity, follows.follow("1"))
    }

    @Test
    fun `rejected web login`() = runTest {
        respond("""{"error":"Unauthorized","status":401,"message":"The token is invalid."}""", code = 401)
        assertEquals(FollowResult.WebLoginRejected, follows.unfollow("1"))
    }

    @Test
    fun `error codes from Twitch are passed on`() = runTest {
        respond("""{"data":{"followUser":{"follow":null,"error":{"code":"TOO_MANY_FOLLOWS"}}}}""")
        assertEquals(FollowResult.Failed("TOO_MANY_FOLLOWS"), follows.follow("1"))
    }

    @Test
    fun `unfollow succeeds`() = runTest {
        respond("""{"data":{"unfollowUser":{"follow":{"followedAt":"2026-01-01T00:00:00Z"}}}}""")
        assertEquals(FollowResult.Success, follows.unfollow("1"))
        assertTrue(server.takeRequest().body!!.utf8().contains("unfollowUser"))
    }

    @Test
    fun `no web login sends nothing`() = runTest {
        token = null
        assertEquals(FollowResult.NoWebLogin, follows.follow("1"))
        assertEquals(0, server.requestCount)
    }

    @Test
    fun `network failure does not throw`() = runTest {
        server.close()
        assertTrue(follows.follow("1") is FollowResult.Failed)
    }

    private companion object {
        const val INTEGRITY_REFUSAL = """{"errors":[{"message":"failed integrity check","extensions":{"code":"IntegrityCheckFailed"}}]}"""
    }
}
