package app.ultraviolet.twitch

import app.ultraviolet.twitch.publicapi.ViewerGql
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class VideoViewedTest {
    @Test fun `how far a past broadcast was watched, taken or refused`() = runTest {
        MockWebServer().use { server ->
            fun answer(body: String) = server.enqueue(MockResponse.Builder().body(body).build())
            answer("""{"data":{"updateUserViewedVideo":{"video":{"id":"9"}}}}""")
            answer("""{"data":{"updateUserViewedVideo":null}}""")
            server.start()
            val gql = ViewerGql(OkHttpClient(), webToken = { "tok" }, gqlUrl = server.url("/gql").toString())
            assertNull(gql.videoViewed("1", "9", 40))
            assertEquals("No answer from Twitch", gql.videoViewed("1", "9", 60))
            val input = Json.parseToJsonElement(server.takeRequest().body!!.utf8()).jsonObject["variables"]!!.jsonObject["input"]
            assertEquals("""{"userID":"1","videoID":"9","position":40,"videoType":"VOD"}""", input.toString())
        }
    }
}
