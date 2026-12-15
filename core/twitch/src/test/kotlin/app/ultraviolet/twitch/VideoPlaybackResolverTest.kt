package app.ultraviolet.twitch

import app.ultraviolet.twitch.playback.VideoPlaybackException
import app.ultraviolet.twitch.playback.VideoPlaybackResolver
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

class VideoPlaybackResolverTest {
    private val server = MockWebServer()
    private var login: String? = null
    private lateinit var resolver: VideoPlaybackResolver

    @Before fun setUp() {
        server.start()
        val base = server.url("/").toString().trimEnd('/')
        resolver = VideoPlaybackResolver(OkHttpClient(), gqlUrl = "$base/gql", usherUrl = base, webAuthToken = { login })
    }

    @After fun tearDown() = server.close()

    @Test fun `a video plays from usher's VOD playlist with its token`() = runTest {
        server.enqueue(MockResponse.Builder().body("""{"data":{"videoPlaybackAccessToken":{"value":"{\"vod_id\":1}","signature":"sig1"}}}""").build())
        server.enqueue(MockResponse.Builder().body("#EXTM3U").build())
        val v = resolver.video("123")
        assertTrue(v.url.contains("/vod/v2/123.m3u8"))
        assertTrue(v.url.contains("sig=sig1"))
        assertFalse(v.authenticated)
        val token = server.takeRequest().body!!.utf8()
        assertTrue(token.contains("\"isVod\":true") && token.contains("\"vodID\":\"123\""))
    }

    @Test fun `a sub-only video says so`() = runTest {
        server.enqueue(MockResponse.Builder().body("""{"data":{"videoPlaybackAccessToken":{"value":"v","signature":"s"}}}""").build())
        server.enqueue(MockResponse.Builder().code(403).body("""[{"error":"vod_manifest_restricted"}]""").build())
        try {
            resolver.video("5")
            fail()
        } catch (e: VideoPlaybackException.SubscribersOnly) {
        }
    }

    @Test fun `a refused login is dropped, then the written-out query follows an unknown hash`() = runTest {
        login = "tok"
        server.enqueue(MockResponse.Builder().code(401).body("""{"error":"Unauthorized"}""").build())
        server.enqueue(MockResponse.Builder().body("""{"errors":[{"message":"PersistedQueryNotFound"}]}""").build())
        server.enqueue(MockResponse.Builder().body("""{"data":{"videoPlaybackAccessToken":{"value":"v","signature":"s"}}}""").build())
        server.enqueue(MockResponse.Builder().body("#EXTM3U").build())
        assertFalse(resolver.video("9").authenticated)
        assertTrue(server.takeRequest().headers["Authorization"] == "OAuth tok")
        assertTrue(server.takeRequest().headers["Authorization"] == null)
        assertTrue(server.takeRequest().body!!.utf8().contains("videoPlaybackAccessToken(id:"))
    }

    @Test fun `a gone video is not found`() = runTest {
        server.enqueue(MockResponse.Builder().body("""{"data":{"videoPlaybackAccessToken":null}}""").build())
        try {
            resolver.video("0")
            fail()
        } catch (e: VideoPlaybackException.NotFound) {
        }
    }

    @Test fun `a clip's files come signed, best first`() = runTest {
        server.enqueue(
            MockResponse.Builder().body(
                """{"data":{"clip":{"playbackAccessToken":{"value":"v","signature":"s"},"assets":[{"videoQualities":[
                  {"quality":"480","frameRate":30,"sourceURL":"https://x/480.mp4"},
                  {"quality":"1080","frameRate":60,"sourceURL":"https://x/1080.mp4"}]}]}}}""",
            ).build(),
        )
        val clip = resolver.clip("Slug")
        assertEquals(listOf("1080p60", "480p"), clip.qualities.map { it.label })
        assertEquals("https://x/1080.mp4?sig=s&token=v", clip.qualities.first().url)
    }
}
