package app.ultraviolet.twitch

import app.ultraviolet.twitch.moderation.ModError
import app.ultraviolet.twitch.publicapi.ViewerGql
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DeleteOwnMessageTest {
    @Test fun `the website's way, done or refused`() = runTest {
        MockWebServer().use { server ->
            fun answer(body: String) = server.enqueue(MockResponse.Builder().body(body).build())
            answer("""{"data":{"deleteChatMessage":{"responseCode":"SUCCESS"}}}""")
            answer("""{"data":{"deleteChatMessage":{"responseCode":"FORBIDDEN"}}}""")
            answer("""{"data":{"deleteChatMessage":null}}""")
            server.start()
            val gql = ViewerGql(OkHttpClient(), webToken = { "tok" }, gqlUrl = server.url("/gql").toString())
            assertNull(gql.deleteMessage("7", "m-1"))
            assertEquals("FORBIDDEN", gql.deleteMessage("7", "m-1"))
            assertEquals("No answer from Twitch", gql.deleteMessage("7", "m-1"))
            val input = Json.parseToJsonElement(server.takeRequest().body!!.utf8()).jsonObject["variables"]!!.jsonObject["input"]
            assertEquals("""{"channelID":"7","messageID":"m-1"}""", input.toString())
        }
    }

    /** What sends an own message the website's way: the official API refusing it for whose it is. */
    @Test fun `the official API's refusals are told from other failures`() {
        fun error(status: Int, text: String) = ModError.from(TwitchApiException(status, text))
        assertTrue(error(400, "You cannot delete the broadcaster's messages.") is ModError.Protected)
        assertTrue(error(400, "You cannot delete another moderator's messages.") is ModError.Protected)
        assertTrue(error(404, "The message was not found.") is ModError.Gone)
    }
}
