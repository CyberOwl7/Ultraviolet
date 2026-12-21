package app.ultraviolet.twitch

import app.ultraviolet.twitch.auth.DeviceCode
import app.ultraviolet.twitch.auth.DeviceCodeAuth
import app.ultraviolet.twitch.auth.DeviceCodeResult
import kotlinx.coroutines.test.runTest
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.SocketEffect
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class DeviceCodeAuthTest {
    private val server = MockWebServer()
    private lateinit var auth: DeviceCodeAuth

    @Before fun setUp() {
        server.start()
        auth = DeviceCodeAuth(OkHttpClient(), "client", server.url("/").toString().trimEnd('/'), now = { 1000 })
    }

    @After fun tearDown() = server.close()

    @Test
    fun `starts, waits while pending, then returns tokens`() = runTest {
        server.enqueue(json(200, """{"device_code":"dc","user_code":"ABCD","verification_uri":"https://www.twitch.tv/activate?device-code=ABCD","expires_in":1800,"interval":5}"""))
        server.enqueue(json(400, """{"status":400,"message":"authorization_pending"}"""))
        server.enqueue(json(200, """{"access_token":"at","refresh_token":"rt","expires_in":14000,"scope":["user:read:chat"],"token_type":"bearer"}"""))

        val code = auth.start(listOf("user:read:chat"))
        assertEquals("ABCD", code.userCode)
        val first = server.takeRequest()
        assertTrue(first.body!!.utf8().contains("scopes=user%3Aread%3Achat"))

        val result = auth.awaitApproval(code, listOf("user:read:chat")) as DeviceCodeResult.Success
        assertEquals("at", result.tokens.accessToken)
        assertEquals("rt", result.tokens.refreshToken)
        assertEquals(15000, result.tokens.expiresAtEpochSeconds)
        assertTrue(server.takeRequest().body!!.utf8().contains("grant_type=urn"))
    }

    @Test
    fun `keeps waiting when a poll loses its connection`() = runTest {
        val code = DeviceCode("dc", "ABCD", "https://www.twitch.tv/activate?device-code=ABCD", 1800, 5)
        server.enqueue(MockResponse.Builder().onRequestStart(SocketEffect.CloseSocket()).build())
        server.enqueue(json(200, """{"access_token":"at","refresh_token":"rt","expires_in":14000,"scope":[],"token_type":"bearer"}"""))

        val result = auth.awaitApproval(code, emptyList()) as DeviceCodeResult.Success
        assertEquals("at", result.tokens.accessToken)
        assertEquals(2, server.requestCount)
    }

    @Test
    fun `keeps waiting when Twitch answers a poll with a server error or too many requests`() = runTest {
        val code = DeviceCode("dc", "ABCD", "https://www.twitch.tv/activate?device-code=ABCD", 1800, 5)
        server.enqueue(MockResponse.Builder().code(503).body("Service Unavailable").build())
        server.enqueue(json(429, """{"status":429,"message":"Too Many Requests"}"""))
        server.enqueue(json(200, """{"access_token":"at","refresh_token":"rt","expires_in":14000,"scope":[],"token_type":"bearer"}"""))

        val result = auth.awaitApproval(code, emptyList()) as DeviceCodeResult.Success
        assertEquals("at", result.tokens.accessToken)
        assertEquals(3, server.requestCount)
    }

    @Test
    fun `validate returns null for a rejected token`() = runTest {
        server.enqueue(json(401, """{"status":401,"message":"invalid access token"}"""))
        assertNull(auth.validate("bad"))
        assertEquals("OAuth bad", server.takeRequest().headers["Authorization"])
    }

    private fun json(code: Int, body: String) =
        MockResponse.Builder().code(code).addHeader("Content-Type", "application/json").body(body).build()
}
