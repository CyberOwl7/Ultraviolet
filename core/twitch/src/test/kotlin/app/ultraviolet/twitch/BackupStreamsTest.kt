package app.ultraviolet.twitch

import app.ultraviolet.twitch.playback.BackupStreams
import app.ultraviolet.twitch.playback.MasterPlaylist
import app.ultraviolet.twitch.playback.PlaybackResolver
import app.ultraviolet.twitch.playback.PlayerIdentity
import app.ultraviolet.twitch.playback.Variant
import app.ultraviolet.twitch.playback.VideoCodec
import kotlinx.coroutines.test.runTest
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class BackupStreamsTest {
    private val server = MockWebServer()
    private lateinit var backups: BackupStreams
    private val gqlRequests = java.util.concurrent.atomic.AtomicInteger()
    /** Player types whose copy only announces ads so far (DATERANGE, no ad segment yet). */
    private val announcing = mutableSetOf<String>()
    /** Player types whose copy of the stream has ads. */
    private val withAds = mutableSetOf("embed")
    private val refused = mutableSetOf<String>()
    /** Player types whose copy comes in 480p only. */
    private val small = mutableSetOf<String>()
    private var clockMs = 0L

    private fun media(ads: Boolean) = buildString {
        append("#EXTM3U\n#EXT-X-TARGETDURATION:2\n#EXT-X-MEDIA-SEQUENCE:1\n")
        append("#EXT-X-PROGRAM-DATE-TIME:2026-11-23T10:00:00.000Z\n#EXTINF:2.000,live\nseg1.ts\n")
        append("#EXT-X-PROGRAM-DATE-TIME:2026-11-23T10:00:02.000Z\n")
        append(if (ads) "#EXTINF:2.000,Amazon|1\nad.ts\n" else "#EXTINF:2.000,live\nseg2.ts\n")
    }

    @Before fun setUp() {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.url.encodedPath
                return when {
                    path == "/gql" -> {
                        gqlRequests.incrementAndGet()
                        val type = Regex("\"playerType\":\"([a-z]+)\"").find(request.body!!.utf8())!!.groupValues[1]
                        if (type in refused) {
                            MockResponse.Builder().body("""{"data":{"streamPlaybackAccessToken":{"value":"v","signature":"s","authorization":{"isForbidden":true,"forbiddenReasonCode":"X"}}}}""").build()
                        } else {
                            MockResponse.Builder().body("""{"data":{"streamPlaybackAccessToken":{"value":"v","signature":"$type","authorization":{"isForbidden":false}}}}""").build()
                        }
                    }
                    path.startsWith("/api/channel/hls/") -> {
                        val type = request.url.queryParameter("sig")!!
                        MockResponse.Builder().body(
                            "#EXTM3U\n" +
                                (if (type in small) "" else "#EXT-X-MEDIA:TYPE=VIDEO,GROUP-ID=\"720p30\",NAME=\"720p\"\n" +
                                    "#EXT-X-STREAM-INF:BANDWIDTH=3000000,RESOLUTION=1280x720,VIDEO=\"720p30\"\n/v/$type/720p.m3u8\n") +
                                "#EXT-X-STREAM-INF:BANDWIDTH=1000000,RESOLUTION=852x480,VIDEO=\"480p30\"\n/v/$type/480p.m3u8\n",
                        ).build()
                    }
                    path.startsWith("/v/") -> {
                        val type = path.split('/')[2]
                        val body = media(type in withAds).let {
                            if (type in announcing) it.replace("#EXT-X-MEDIA-SEQUENCE:1\n", "#EXT-X-MEDIA-SEQUENCE:1\n" + ANNOUNCE) else it
                        }
                        MockResponse.Builder().body(body).build()
                    }
                    else -> MockResponse.Builder().code(404).build()
                }
            }
        }
        server.start()
        val base = server.url("/").toString().trimEnd('/')
        val http = OkHttpClient()
        val resolver = PlaybackResolver(http, gqlUrl = "$base/gql", usherUrl = base)
        backups = BackupStreams(
            resolver, http,
            { listOf(PlayerIdentity("embed", "web"), PlayerIdentity("popout", "web"), PlayerIdentity("autoplay", "android")) },
            clock = { clockMs },
        )
    }

    @After fun tearDown() = server.close()

    @Test
    fun `skips players that get ads and remembers the one that worked`() = runTest {
        val target = Variant("x", "720p", 720, 0)
        val backup = backups.find("someone", target)!!
        assertEquals("popout", backup.player.playerType)
        assertEquals("720p", backup.variant.name)
        assertEquals(PlayerIdentity("popout", "web"), backups.preferred)
        assertTrue("#EXT-X-STREAM-INF" in backup.masterPlaylist) // what the player is given for it
        val segs = backups.segments(backup).window.segments
        assertEquals(2, segs.size)
        assertEquals(server.url("/v/popout/seg2.ts").toString(), segs[1].uri) // relative URIs resolved
    }

    @Test
    fun `refused players are skipped and none at all means no backup`() = runTest {
        refused += "popout"
        assertEquals("autoplay", backups.find("someone", null)!!.player.playerType)
        withAds += "autoplay"
        assertNull(backups.find("someone", null))
    }

    @Test
    fun `same rendition means same name and height`() {
        assertTrue(MasterPlaylist.sameRendition(Variant("a", "1440p60", 1440, 9), Variant("b", "1440p60", 1440, 9)))
        assertTrue(MasterPlaylist.sameRendition(Variant("a", "1080p60 (source)", 1080, 6), Variant("b", "1080p60", 1080, 6)))
        assertFalse(MasterPlaylist.sameRendition(Variant("a", "1080p60", 1080, 6), Variant("b", "1440p60", 1440, 9)))
        assertFalse(MasterPlaylist.sameRendition(Variant("a", "720p60", 720, 3), Variant("b", "720p30", 720, 2)))
        assertFalse(MasterPlaylist.sameRendition(null, Variant("b", "720p", 720, 2)))
    }

    private val h264 = "avc1.64002A,mp4a.40.2"
    private val h265 = "hvc1.2.4.L150.B0,mp4a.40.2"

    @Test
    fun `the video codec is read from the master playlist`() {
        val master = """
            #EXTM3U
            #EXT-X-STREAM-INF:BANDWIDTH=9000000,RESOLUTION=1920x1080,CODECS="$h265",VIDEO="1080p60"
            https://video.example/hevc.m3u8
            #EXT-X-STREAM-INF:BANDWIDTH=6000000,RESOLUTION=1920x1080,CODECS="$h264",VIDEO="1080p60"
            https://video.example/avc.m3u8
            #EXT-X-STREAM-INF:BANDWIDTH=160000,CODECS="mp4a.40.2",VIDEO="audio_only"
            https://video.example/audio.m3u8
        """.trimIndent()
        assertEquals(
            listOf(VideoCodec.H265, VideoCodec.H264, VideoCodec.Unknown),
            MasterPlaylist.parse(master).map { it.videoCodec },
        )
        assertEquals(VideoCodec.AV1, VideoCodec.of("av01.0.08M.08,mp4a.40.2"))
    }

    @Test
    fun `the same quality in another codec is another rendition`() {
        val avc = Variant("a", "1080p60", 1080, 6, h264)
        val hevc = Variant("b", "1080p60", 1080, 9, h265)
        assertFalse(MasterPlaylist.sameRendition(avc, hevc))
        assertTrue(MasterPlaylist.sameRendition(avc, avc.copy(uri = "c")))
        // A playlist without CODECS can't tell: as before, name and height decide.
        assertTrue(MasterPlaylist.sameRendition(avc, Variant("d", "1080p60", 1080, 6)))
    }

    @Test
    fun `the closest quality keeps the codec the phone already plays`() {
        val copy = listOf(
            Variant("hevc1080", "1080p60", 1080, 9, h265),
            Variant("avc1080", "1080p60", 1080, 6, h264),
            Variant("hevc720", "720p60", 720, 4, h265),
            Variant("avc480", "480p30", 480, 2, h264),
        )
        assertEquals("avc1080", MasterPlaylist.closest(copy, Variant("m", "1080p60", 1080, 6, h264))!!.uri)
        assertEquals("hevc1080", MasterPlaylist.closest(copy, Variant("m", "1080p60", 1080, 9, h265))!!.uri)
        // No H.264 720p in the copy: the highest H.264 below it, not the H.265 720p.
        assertEquals("avc480", MasterPlaylist.closest(copy, Variant("m", "720p60", 720, 3, h264))!!.uri)
    }

    @Test
    fun `closest variant prefers the same name, then the next lower quality`() {
        val vs = listOf(Variant("a", "1080p60", 1080, 6), Variant("b", "480p", 480, 1), Variant("c", "audio_only", 0, 0))
        assertEquals("b", MasterPlaylist.closest(vs, Variant("x", "720p", 720, 0))!!.uri)
        assertEquals("a", MasterPlaylist.closest(vs, Variant("x", "1080p60", 1080, 0))!!.uri)
        assertEquals("c", MasterPlaylist.closest(vs, Variant("x", "audio_only", 0, 0))!!.uri)
        assertEquals("a", MasterPlaylist.closest(vs, null)!!.uri)
    }

    @Test
    fun `a player's copy is reused across breaks, also when it had ads`() = runTest {
        backups.find("someone", Variant("x", "720p", 720, 0))!!
        val after = gqlRequests.get()
        assertTrue("$after tokens", after in 2..3) // embed (ads), popout (clean), autoplay if it was asked meanwhile
        backups.find("someone", null)!!
        assertEquals(after, gqlRequests.get()) // popout's session was kept
        // It gets ads, and so did the others: nobody is asked for a new session, which would start with ads as well.
        withAds += listOf("popout", "autoplay")
        assertNull(backups.find("someone", null))
        assertEquals(3, gqlRequests.get())
        // The ads of a session end; found by reading it again.
        withAds -= "embed"
        assertEquals("embed", backups.find("someone", null)!!.player.playerType)
        assertEquals(3, gqlRequests.get())
    }

    @Test
    fun `a session that keeps having ads is replaced`() = runTest {
        withAds += listOf("popout", "autoplay")
        assertNull(backups.find("someone", null))
        clockMs += BackupStreams.RENEW_AFTER_ADS_MS - 1
        assertNull(backups.find("someone", null))
        assertEquals(3, gqlRequests.get())
        clockMs += 1
        assertNull(backups.find("someone", null))
        assertEquals(6, gqlRequests.get())
        assertNull(backups.find("someone", null))
        assertEquals(6, gqlRequests.get()) // the new ones get their time too
    }

    @Test
    fun `the stream's own quality is preferred to a smaller copy, which is still better than none`() = runTest {
        withAds.clear()
        small += "embed"
        val target = Variant("x", "720p", 720, 0)
        val full = backups.find("someone", target)!!
        assertEquals("720p", full.variant.name)
        withAds += listOf("popout", "autoplay")
        val lower = backups.find("someone", target)!!
        assertEquals("embed" to "480p30", lower.player.playerType to lower.variant.name)
    }

    @Test
    fun `a copy that already announces ads is only the fallback`() = runTest {
        withAds.clear()
        announcing += "embed"
        assertTrue(backups.find("someone", null)!!.player.playerType != "embed")
        announcing += listOf("popout", "autoplay")
        assertTrue(backups.segments(backups.find("someone", null)!!).adsSoon) // none is clean
    }

    @Test
    fun `segments report ads in the backup without throwing its live segments away`() = runTest {
        val backup = backups.find("someone", null)!!
        withAds += "popout"
        val segs = backups.segments(backup)
        assertTrue(segs.ads)
        assertEquals(1, segs.window.segments.size)
    }

    @Test
    fun `the backup follows the main stream's quality without asking for a new token`() = runTest {
        val backup = backups.find("someone", Variant("x", "720p", 720, 0))!!
        val tokens = gqlRequests.get()
        val lower = backups.inQuality(backup, Variant("y", "480p30", 480, 0))
        assertEquals("480p30", lower.variant.name)
        assertEquals(backup.player, lower.player)
        assertEquals(tokens, gqlRequests.get())
        // Already the closest: the same object back.
        assertTrue(backups.inQuality(lower, Variant("z", "480p30", 480, 0)) === lower)
    }

    @Test
    fun `the likeliest copies are ready ahead of a break and kept without new tokens`() = runTest {
        backups.prepare("someone")
        assertEquals(BackupStreams.KEPT_READY, gqlRequests.get())
        withAds.clear()
        repeat(20) {
            clockMs += BackupStreams.KEEP_WARM_MS
            backups.prepare("someone")
        }
        backups.find("someone", null)!!
        assertEquals(BackupStreams.KEPT_READY, gqlRequests.get())
        // Before the playlists of a session stop answering, a new one is asked for.
        clockMs = BackupStreams.SESSION_MAX_MS
        backups.prepare("someone")
        assertEquals(2 * BackupStreams.KEPT_READY, gqlRequests.get())
    }

    private companion object {
        const val ANNOUNCE = "#EXT-X-DATERANGE:ID=\"stitched-ad-1\",CLASS=\"twitch-stitched-ad\",START-DATE=\"2026-11-23T10:00:30.000Z\",DURATION=30\n"
    }
}
