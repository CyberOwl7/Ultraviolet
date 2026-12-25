package app.ultraviolet.twitch

import app.ultraviolet.twitch.publicapi.ViewerGql.LastStream
import app.ultraviolet.twitch.publicapi.ViewerGql
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LastStreamsTest {
    private fun answers(vararg bodies: String, use: suspend (ViewerGql, MockWebServer) -> Unit) = MockWebServer().use { server ->
        bodies.forEach { server.enqueue(MockResponse.Builder().code(200).body(it).build()) }
        server.start()
        runBlocking { use(ViewerGql(OkHttpClient(), webToken = { "tok" }, gqlUrl = server.url("/gql").toString()), server) }
    }

    @Test fun `channels gone or that never streamed are left out, and no login is sent`() = answers(
        """{"data":{"users":[{"id":"1","lastBroadcast":{"id":"s1","startedAt":"2026-12-25T06:00:00Z"}},null,
           {"id":"3","lastBroadcast":{"id":null,"startedAt":null}},{"id":"4","lastBroadcast":null}]}}""",
    ) { gql, server ->
        assertEquals(mapOf("1" to LastStream("s1", "2026-12-25T06:00:00Z")), gql.lastStreams(listOf("1", "2", "3", "4")))
        assertNull(server.takeRequest().headers["Authorization"])
    }

    @Test fun `a hundred channels to a request`() = answers("""{"data":{"users":[]}}""", """{"data":{"users":[]}}""") { gql, server ->
        gql.lastStreams(List(101) { "$it" })
        assertEquals(2, server.requestCount)
    }

    @Test fun `an answer without the channels is a failure, not channels that never streamed`() = answers("""{"data":{}}""") { gql, _ ->
        assertTrue(runCatching { gql.lastStreams(listOf("1")) }.isFailure)
    }
}
