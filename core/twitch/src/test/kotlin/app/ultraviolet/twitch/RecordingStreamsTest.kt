package app.ultraviolet.twitch

import app.ultraviolet.twitch.playback.RecordingStreams
import app.ultraviolet.twitch.playback.Variant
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
import org.junit.Before
import org.junit.Test

class RecordingStreamsTest {
    private val server = MockWebServer()
    private val asked = mutableListOf<String>()
    private var status = "RECORDING"
    private var usherCode = 200
    private var folder = "abc"
    private var over = false
    private var now = 0L
    private lateinit var recordings: RecordingStreams
    private val target = Variant("https://x/720.m3u8", "720p60", 720, 3_000_000)

    @Before fun setUp() {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val base = server.url("/").toString().trimEnd('/')
                val path = request.url.encodedPath
                val body = when {
                    path == "/gql" && "videoPlaybackAccessToken" in request.body!!.utf8() || "PlaybackAccessToken" in request.body?.utf8().orEmpty() ->
                        """{"data":{"videoPlaybackAccessToken":{"value":"v","signature":"s"}}}""".also { asked += "token" }
                    path == "/gql" -> """{"data":{"user":{"videos":{"edges":[{"node":{"id":"77","status":"$status"}}]}}}}""".also { asked += "videos" }
                    path == "/vod/77.m3u8" -> (
                        "#EXTM3U\n" + listOf("chunked" to 1080, "720p60" to 720).joinToString("") { (name, h) ->
                            "#EXT-X-MEDIA:TYPE=VIDEO,GROUP-ID=\"$name\",NAME=\"${h}p60\"\n#EXT-X-STREAM-INF:BANDWIDTH=${h}000,RESOLUTION=1x$h,VIDEO=\"$name\"\n$base/$folder/$name/index-dvr.m3u8\n"
                        }
                        ).also { asked += "master" }
                    else -> {
                        asked += path
                        "#EXTM3U\n#EXT-X-PLAYLIST-TYPE:EVENT\n#EXT-X-TWITCH-TOTAL-SECS:120.000\n" + (0..11).joinToString("") { "#EXTINF:10.000,\n$it.ts\n" } + if (over) "#EXT-X-ENDLIST\n" else ""
                    }
                }
                return MockResponse.Builder().code(if (path.startsWith("/vod/")) usherCode else 200).body(body).build()
            }
        }
        server.start()
        val base = server.url("/").toString().trimEnd('/')
        val http = OkHttpClient()
        recordings = RecordingStreams(http, VideoPlaybackResolver(http, "$base/gql", base), "$base/gql") { now }
    }

    @After fun tearDown() = server.close()

    @Test fun `the newest part of a recording comes in the stream's own quality`() = runTest {
        val found = recordings.newest("Someone", target)!!
        assertEquals("720p60", found.quality)
        assertTrue(found.window.recording)
        assertEquals(120.0, found.window.endSeconds!!, 0.0)
        assertEquals("11.ts", found.window.segments.last().uri.substringAfterLast('/'))
        assertTrue(found.window.segments.all { "/abc/720p60/" in it.uri && it.uri.startsWith("http") })
        assertEquals(listOf("videos", "token", "master", "/abc/720p60/index-dvr.m3u8"), asked)
        // Looked up once; from then on only its playlist is read.
        asked.clear()
        recordings.newest("someone", target)
        assertEquals(listOf("/abc/720p60/index-dvr.m3u8"), asked)
    }

    @Test fun `an earlier stream's video isn't the recording`() = runTest {
        status = "RECORDED"
        assertNull(recordings.newest("someone", target))
        assertEquals(listOf("videos"), asked)
        // Not asked again at every turn; a stream that has just started may still get one.
        assertNull(recordings.newest("someone", target))
        assertEquals(1, asked.size)
        status = "RECORDING"
        now += 61_000
        assertTrue(recordings.newest("someone", target) != null)
    }

    @Test fun `a recording kept for subscribers isn't used`() = runTest {
        usherCode = 403
        assertNull(recordings.newest("someone", target))
    }

    @Test fun `playlists made for one viewer aren't used, they can have ads`() = runTest {
        folder = "v1/vod"
        assertNull(recordings.newest("someone", target))
    }

    @Test fun `once the stream is over there is nothing to go on with`() = runTest {
        over = true
        assertNull(recordings.newest("someone", target))
    }
}
