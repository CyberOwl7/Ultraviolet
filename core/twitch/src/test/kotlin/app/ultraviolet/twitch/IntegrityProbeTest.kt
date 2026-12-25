package app.ultraviolet.twitch

import app.ultraviolet.twitch.check.IntegrityProbe
import app.ultraviolet.twitch.check.IntegrityProbe.Result
import kotlinx.coroutines.test.runTest
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test

class IntegrityProbeTest {
    private val server = MockWebServer()
    private lateinit var probe: IntegrityProbe

    @Before fun setUp() {
        server.start()
        probe = IntegrityProbe(OkHttpClient(), server.url("/gql").toString())
    }

    @After fun tearDown() = server.close()

    private fun respond(body: String, code: Int = 200) = server.enqueue(MockResponse.Builder().code(code).body(body).build())

    @Test
    fun `the second page tells`() = runTest {
        respond(PAGE)
        respond(PAGE)
        assertEquals(Result.Passed, probe.ask("tv", "token"))
        server.takeRequest()
        assertEquals("abc", TwitchJson.parseToJsonElement(server.takeRequest().body!!.utf8()).let { it as kotlinx.serialization.json.JsonObject }.obj("variables")!!.str("after"))
        respond(PAGE)
        respond(INTEGRITY_REFUSAL)
        assertEquals(Result.Refused, probe.ask("web", "token"))
    }

    @Test
    fun `a token from Twitch's page gets it past the check`() = runTest {
        respond(PAGE)
        respond(INTEGRITY_REFUSAL)
        respond(PAGE)
        assertEquals(Result.Passed, probe.ask("web", "token", grab = FakeIntegrityGrab(null, integrityToken("grabbed"))))
        repeat(2) { assertEquals(null, server.takeRequest().headers["Client-Integrity"]) }
        assertEquals("grabbed", server.takeRequest().headers["Client-Integrity"])
    }

    @Test
    fun `a login Twitch doesn't take is no integrity problem`() = runTest {
        respond("""{"error":"Unauthorized","status":401,"message":"The \"Authorization\" token is invalid."}""", 401)
        assertEquals(Result.LoginRejected, probe.ask("web", "token"))
        respond("""{"data":{"streams":{"edges":[]}}}""")
        assertEquals(Result.Failed("No streams in Twitch's answer"), probe.ask("web", "token"))
    }

    private companion object {
        const val INTEGRITY_REFUSAL = """{"errors":[{"message":"failed integrity check","extensions":{"code":"IntegrityCheckFailed"}}]}"""
        const val PAGE = """{"data":{"streams":{"edges":[{"cursor":"abc","node":{"id":"1"}}]}}}"""
    }
}
