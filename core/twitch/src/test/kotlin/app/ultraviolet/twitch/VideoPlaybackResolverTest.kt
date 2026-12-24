package app.ultraviolet.twitch

import app.ultraviolet.twitch.playback.VideoPlayback
import app.ultraviolet.twitch.playback.VideoPlaybackException
import app.ultraviolet.twitch.playback.VideoPlaybackResolver
import kotlinx.coroutines.test.runTest
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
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
        resolver.video("9")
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

    /** Answers by address: the video's folder has [files] ("720p60" → its playlist). */
    private fun folderOf(files: Map<String, String>): MutableList<String> {
        val asked = java.util.Collections.synchronizedList(mutableListOf<String>())
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.url.encodedPath
                asked += path
                if (path == "/gql") return MockResponse.Builder().body("""{"data":{"video":{"seekPreviewsURL":"${server.url("/abc_folder/storyboards/77-info.json")}"}}}""").build()
                val file = files[path.removePrefix("/abc_folder/").removeSuffix("/index-dvr.m3u8")] ?: return MockResponse.Builder().code(403).build()
                return MockResponse.Builder().body(file).build()
            }
        }
        return asked
    }

    private fun quality(id: String, url: String, more: String = "") =
        "#EXT-X-STREAM-INF:BANDWIDTH=1,STABLE-VARIANT-ID=\"$id\",VIDEO=\"$id\"$more\n$url"

    @Test fun `a video with ads built in plays from its own files`() = runTest {
        folderOf(mapOf("chunked" to "#EXTM3U\n#EXTINF:10,\n0.ts\n", "720p60" to "#EXTM3U\n#EXTINF:10,\n0.ts\n", "480p30" to "#EXTM3U\n"))
        val sent = VideoPlayback(
            "https://usher.example/vod/v2/77.m3u8",
            listOf(
                "#EXTM3U",
                quality("1080p60", "https://a.playlist.example/v1/vod/x1.m3u8", ",IVS-VARIANT-SOURCE=\"source\""),
                quality("720p60", "https://a.playlist.example/v1/vod/x2.m3u8"),
                // Its file has nothing in it, and there is none for the last.
                quality("480p30", "https://a.playlist.example/v1/vod/x3.m3u8"),
                quality("360p30", "https://a.playlist.example/v1/vod/x4.m3u8"),
                quality("audio_only", "https://cdn.example/abc/audio_only/index-dvr.m3u8"),
            ).joinToString("\n"),
        )
        assertTrue(sent.hasAds)
        val plain = resolver.withoutAds("77", sent)!!
        val base = server.url("/abc_folder").toString()
        assertEquals(sent.url, plain.url)
        assertEquals(
            listOf(
                "#EXTM3U",
                quality("1080p60", "$base/chunked/index-dvr.m3u8", ",IVS-VARIANT-SOURCE=\"source\""),
                quality("720p60", "$base/720p60/index-dvr.m3u8"),
                quality("audio_only", "https://cdn.example/abc/audio_only/index-dvr.m3u8"),
            ).joinToString("\n"),
            plain.masterPlaylist,
        )
    }

    @Test fun `a video without ads, or without files of its own, plays as Twitch sent it`() = runTest {
        val asked = folderOf(emptyMap())
        assertNull(resolver.withoutAds("77", VideoPlayback("https://x", "#EXTM3U\n" + quality("720p60", "https://cdn.example/abc/720p60/index-dvr.m3u8"))))
        assertEquals(emptyList<String>(), asked)
        assertNull(resolver.withoutAds("77", VideoPlayback("https://x", "#EXTM3U\n" + quality("720p60", "https://a.example/v1/vod/x.m3u8"))))
    }

    @Test fun `muted parts are asked for as Twitch has them`() {
        assertEquals("#EXTINF:10,\n4.ts\n#EXTINF:10,\n5-muted.ts", VideoPlaybackResolver.mutedParts("#EXTINF:10,\n4.ts\n#EXTINF:10,\n5-unmuted.ts"))
    }

    @Test fun `a clip's files come signed, best first`() = runTest {
        server.enqueue(
            MockResponse.Builder().body(
                """{"data":{"clip":{"playbackAccessToken":{"value":"v","signature":"s"},"assets":[{"videoQualities":[
                  {"quality":"480","frameRate":30,"sourceURL":"https://x/480.mp4"},
                  {"quality":"1080","frameRate":60,"sourceURL":"https://x/1080.mp4"},
                  {"quality":"2160","frameRate":60,"sourceURL":"http://x/unencrypted.mp4"}]}]}}}""",
            ).build(),
        )
        val clip = resolver.clip("Slug")
        assertEquals(listOf("1080p60", "480p"), clip.qualities.map { it.label })
        assertEquals("https://x/1080.mp4?sig=s&token=v", clip.qualities.first().url)
    }
}
