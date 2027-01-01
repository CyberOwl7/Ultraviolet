package app.ultraviolet.twitch

import app.ultraviolet.twitch.playback.CatchUp
import app.ultraviolet.twitch.playback.CatchUpState
import app.ultraviolet.twitch.playback.LatencyMode
import app.ultraviolet.twitch.playback.LiveBandwidth
import app.ultraviolet.twitch.playback.LowLatencyPlaylist
import app.ultraviolet.twitch.playback.MasterPlaylist
import app.ultraviolet.twitch.playback.ServerClock
import app.ultraviolet.twitch.playback.VariantFilter
import app.ultraviolet.twitch.playback.VariantRestriction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackTimingTest {
    // ---- ServerClock -------------------------------------------------------------------------------------------

    private var wall = 1_000_000L
    private var mono = 0L
    private fun clock() = ServerClock(wallMs = { wall }, monotonicMs = { mono })

    @Test fun `device clock ahead is found from narrow samples`() {
        val c = clock()
        // Device is 3 s ahead: server time = device time - 3000. Round trips of 100 ms.
        c.onSample(serverMs = 10_000 - 3_000 + 50, resolutionMs = 10, sentAtMs = 10_000, receivedAtMs = 10_100)
        val ahead = c.deviceAheadMs!!
        assertTrue("got $ahead", ahead in 2_900..3_100)
    }

    @Test fun `one second Date headers narrow down over several samples`() {
        val c = clock()
        // True offset: device 2.4 s ahead. Date headers truncate to the second.
        for (t in listOf(20_000L, 21_300L, 22_700L, 23_100L, 24_550L, 25_900L)) {
            val server = t + 50 - 2_400
            c.onSample(serverMs = server / 1000 * 1000, resolutionMs = 1_000, sentAtMs = t, receivedAtMs = t + 100)
        }
        val ahead = c.deviceAheadMs!!
        assertTrue("got $ahead", ahead in 2_200..2_600)
    }

    @Test fun `a wide single sample says nothing yet`() {
        val c = clock()
        c.onSample(serverMs = 5_000, resolutionMs = 1_000, sentAtMs = 5_000, receivedAtMs = 5_900)
        assertNull(c.deviceAheadMs)
    }

    @Test fun `small offsets read as zero`() {
        val c = clock()
        c.onSample(serverMs = 10_000 + 40, resolutionMs = 10, sentAtMs = 10_000, receivedAtMs = 10_080)
        assertEquals(0L, c.deviceAheadMs)
    }

    @Test fun `a wall clock change forgets old samples`() {
        val c = clock()
        c.onSample(serverMs = 7_050, resolutionMs = 10, sentAtMs = 10_000, receivedAtMs = 10_100)
        assertTrue(c.deviceAheadMs!! > 2_000)
        wall += 3_000 // NTP fixed the clock
        c.onSample(serverMs = 20_050, resolutionMs = 10, sentAtMs = 20_000, receivedAtMs = 20_100)
        assertEquals(0L, c.deviceAheadMs)
    }

    @Test fun `server time is read from Twitch's master playlist`() {
        val master = "#EXTM3U\n#EXT-X-TWITCH-INFO:NODE=\"video-edge\",SERVER-TIME=\"1732400000.12\",USER-IP=\"x\"\n"
        assertEquals(1_732_400_000_120L, ServerClock.twitchServerTimeMs(master))
        assertNull(ServerClock.twitchServerTimeMs("#EXTM3U\n"))
    }

    // ---- CatchUp -----------------------------------------------------------------------------------------------

    @Test fun `low latency aims for one second at the least`() {
        assertEquals(1_000L, LatencyMode.Low.targetMs)
        val c = CatchUp(LatencyMode.Low, 1.1f)
        val d = c.update(liveOffsetMs = 1_200, bufferedMs = 600, nowMs = 0)
        assertEquals(CatchUpState.Steady, d.state)
        assertEquals(1f, d.speed)
        assertEquals(200L, d.behindTargetMs)
    }

    @Test fun `catch-up speed is proportional to the distance, up to the maximum`() {
        val near = CatchUp(LatencyMode.Low, 1.25f)
        val far = CatchUp(LatencyMode.Low, 1.25f)
        val n = near.update(1_400, 2_000, 0) // 0.4 s behind
        val f = far.update(3_000, 2_000, 0) // 2 s behind: past fullSpeedBehindMs
        assertEquals(1.25f, f.desiredSpeed)
        assertTrue("near ${n.desiredSpeed} far ${f.desiredSpeed}", n.desiredSpeed > 1f && n.desiredSpeed < f.desiredSpeed)
        // Not limited to a few fixed speeds.
        assertTrue("got ${n.desiredSpeed}", n.desiredSpeed !in listOf(1.05f, 1.1f, 1.15f, 1.25f))
        assertEquals(CatchUpState.CatchingUp, n.state)
    }

    @Test fun `speed glides up in small spaced steps`() {
        val c = CatchUp(LatencyMode.Low, 1.25f)
        var speed = c.update(3_000, 2_000, 0).speed
        assertEquals(1.05f, speed) // the first step is at most MAX_RISE
        // Within the minimum interval nothing changes.
        assertEquals(1.05f, c.update(3_000, 2_000, 100).speed)
        val seen = mutableListOf(speed)
        for (t in 1..6) {
            speed = c.update(3_000, 2_000, t * 500L).speed
            seen += speed
        }
        assertEquals(1.25f, speed)
        seen.zipWithNext().forEach { (a, b) -> assertTrue("$a -> $b", b - a <= CatchUp.MAX_RISE + 1e-4f) }
    }

    @Test fun `catches up with hysteresis and glides back to normal`() {
        val c = CatchUp(LatencyMode.Low, 1.1f)
        assertTrue(c.update(1_400, 800, 0).speed > 1f)
        // 0.1 s behind: keeps going (stop threshold is 0.06 s), at the least catch-up speed.
        assertEquals(1f + CatchUp.MIN_CATCH_UP, c.update(1_100, 800, 1_000).desiredSpeed)
        assertEquals(1f, c.update(1_050, 800, 2_000).desiredSpeed)
        assertEquals(1f, c.update(1_050, 800, 3_000).speed)
        // 0.2 s behind again: not enough to start.
        assertEquals(1f, c.update(1_200, 800, 4_000).speed)
    }

    @Test fun `a maximum just above normal speed is used as it is`() {
        // The setting's slider goes in hundredths: 1.01 is below the least catch-up step (1.02).
        val c = CatchUp(LatencyMode.Low, 1.01f)
        val d = c.update(3_000, 2_000, 0)
        assertEquals(1.01f, d.desiredSpeed)
        assertEquals(1.01f, d.speed)
        assertEquals(CatchUpState.CatchingUp, d.state)
    }

    @Test fun `normal mode is more relaxed`() {
        val c = CatchUp(LatencyMode.Normal, 1.1f)
        assertEquals(1f, c.update(7_000, 3_000, 0).speed)
        assertTrue(c.update(8_000, 3_000, 1_000).speed > 1f)
    }

    @Test fun `never speeds up on a thin buffer and eases in proportion on an almost empty one`() {
        val c = CatchUp(LatencyMode.Low, 1.25f)
        assertEquals(1f, c.update(3_000, 300, 0).speed)
        val eased = c.update(3_000, 100, 1_000)
        assertEquals(CatchUpState.Easing, eased.state)
        assertTrue(eased.speed < 1f && eased.speed >= CatchUp.MIN_EASE_SPEED)
        val emptier = CatchUp(LatencyMode.Low, 1.25f).update(3_000, 0, 0)
        assertEquals(0.95f, emptier.desiredSpeed)
        assertTrue(emptier.desiredSpeed < eased.desiredSpeed)
        // Stays slow until the buffer is clearly back.
        assertEquals(CatchUpState.Easing, c.update(3_000, 250, 2_000).state)
        assertTrue(c.update(3_000, 900, 3_000).speed >= 1f)
    }

    @Test fun `a buffer running dry while catching up drops the speed at once`() {
        val c = CatchUp(LatencyMode.Low, 1.25f)
        for (t in 0..6) c.update(3_000, 2_000, t * 500L)
        assertEquals(1.25f, c.update(3_000, 2_000, 3_500).speed)
        // 50 ms later, the buffer is nearly gone: no waiting for the interval, no gliding down from 1.25.
        val d = c.update(3_000, 100, 3_550)
        assertTrue("got ${d.speed}", d.speed < 1f)
    }

    @Test fun `far behind asks for a jump`() {
        val c = CatchUp(LatencyMode.Normal, 1.1f)
        assertEquals(CatchUpState.FarBehind, c.update(90_000, 5_000, 0).state)
    }

    @Test fun `the target comes from outside and stays across a reset`() {
        val c = CatchUp(LatencyMode.Low, 1.1f)
        c.target = 3_500
        assertEquals(3_500L, c.targetMs())
        assertEquals(CatchUpState.Steady, c.update(3_600, 2_000, 0).state)
        c.reset()
        assertEquals(3_500L, c.targetMs())
        c.target = null
        assertEquals(1_000L, c.targetMs())
    }

    @Test fun `startup skip lands on the target inside the buffer`() {
        val c = CatchUp(LatencyMode.Low, 1.1f)
        // Started at a segment start, 1.8 s too far back, 3 s buffered: skip all of it.
        assertEquals(1_800L, c.startupSkipMs(liveOffsetMs = 2_800, bufferedMs = 3_000))
        // Only 1.5 s buffered: skip as far as leaves 0.3 s in the buffer.
        assertEquals(1_200L, c.startupSkipMs(liveOffsetMs = 2_800, bufferedMs = 1_500))
        // Already close enough, or nothing to skip into.
        assertEquals(0L, c.startupSkipMs(liveOffsetMs = 1_150, bufferedMs = 3_000))
        assertEquals(0L, c.startupSkipMs(liveOffsetMs = 2_800, bufferedMs = 200))
        assertEquals(0L, c.startupSkipMs(liveOffsetMs = null, bufferedMs = 3_000))
    }

    @Test fun `unknown latency plays at normal speed`() {
        val d = CatchUp().update(null, 0, 0)
        assertEquals(1f, d.speed)
        assertNull(d.behindTargetMs)
    }

    // ---- LiveBandwidth -----------------------------------------------------------------------------------------

    @Test fun `segments paced by the broadcast don't drag the estimate down`() {
        val b = LiveBandwidth(initialBitsPerSecond = 20_000_000)
        // 2 s of 6.8 Mb/s video arriving over 2 s, again and again: the estimate stays where it was.
        repeat(9) { b.onSegmentLoaded(bytes = 1_700_000, loadMs = 2_050, mediaMs = 2_000) }
        assertEquals(20_000_000L, b.estimate)
        // A segment that was already complete downloads at the connection's speed: a real measurement.
        b.onSegmentLoaded(bytes = 1_700_000, loadMs = 400, mediaMs = 2_000) // 34 Mb/s
        assertEquals(27_000_000L, b.estimate)
    }

    @Test fun `a connection slower than the stream lowers it`() {
        val b = LiveBandwidth(initialBitsPerSecond = 10_000_000)
        b.onSegmentLoaded(bytes = 1_700_000, loadMs = 4_000, mediaMs = 2_000) // 3.4 Mb/s, half real time
        assertEquals(6_700_000L, b.estimate)
    }

    @Test fun `reset starts from another network's figures and climbs only to its ceiling`() {
        val b = LiveBandwidth(initialBitsPerSecond = 20_000_000)
        b.reset(estimate = 2_500_000, ceiling = 4_000_000)
        assertEquals(2_500_000L, b.estimate)
        assertEquals(4_000_000L, b.best)
        // Paced segments probe up 10% every 10 in a row, never past the ceiling.
        repeat(100) { b.onSegmentLoaded(bytes = 500_000, loadMs = 2_000, mediaMs = 2_000) }
        assertEquals(4_000_000L, b.estimate)
        b.reset(estimate = 0) // nothing known: ignored
        assertEquals(4_000_000L, b.estimate)
        b.reset(estimate = 9_000_000, ceiling = 1) // the ceiling is never below the estimate
        assertEquals(9_000_000L, b.best)
    }

    @Test fun `after a drop it probes back up, no further than seen before`() {
        val b = LiveBandwidth(initialBitsPerSecond = 8_000_000)
        b.onSegmentLoaded(bytes = 500_000, loadMs = 4_000, mediaMs = 2_000) // 1 Mb/s: drops to 4.5 Mb/s
        assertEquals(4_500_000L, b.estimate)
        repeat(LiveBandwidth.PROBE_EVERY) { b.onSegmentLoaded(bytes = 250_000, loadMs = 2_000, mediaMs = 2_000) }
        assertEquals(4_950_000L, b.estimate)
        repeat(LiveBandwidth.PROBE_EVERY * 20) { b.onSegmentLoaded(bytes = 250_000, loadMs = 2_000, mediaMs = 2_000) }
        assertEquals(8_000_000L, b.estimate) // the ceiling
    }

    // ---- LowLatencyPlaylist ------------------------------------------------------------------------------------

    private val media = """
        #EXTM3U
        #EXT-X-VERSION:3
        #EXT-X-TARGETDURATION:6
        #EXT-X-MEDIA-SEQUENCE:100
        #EXT-X-PROGRAM-DATE-TIME:2026-11-24T10:00:00.000Z
        #EXTINF:2.000,live
        https://cdn.example/100.ts
        #EXT-X-PROGRAM-DATE-TIME:2026-11-24T10:00:02.000Z
        #EXTINF:2.002,live
        https://cdn.example/101.ts
        #EXT-X-TWITCH-PREFETCH:https://cdn.example/102.ts
        #EXT-X-TWITCH-PREFETCH:https://cdn.example/103.ts
    """.trimIndent()

    @Test fun `prefetch lines become segments`() {
        val out = LowLatencyPlaylist.addPrefetchSegments(media)
        assertFalse("PREFETCH" in out)
        assertTrue(out.contains("#EXTINF:2.002,live\nhttps://cdn.example/102.ts\n#EXTINF:2.002,live\nhttps://cdn.example/103.ts"))
        assertTrue(out.contains("https://cdn.example/101.ts"))
    }

    @Test fun `prefetch is left alone around ads and discontinuities`() {
        val ad = media.replace("#EXTINF:2.002,live", "#EXTINF:2.002,Amazon|123")
        assertEquals(ad, LowLatencyPlaylist.addPrefetchSegments(ad))
        val stitched = "#EXT-X-DATERANGE:ID=\"stitched-ad-1\",CLASS=\"twitch-stitched-ad\"\n$media"
        assertEquals(stitched, LowLatencyPlaylist.addPrefetchSegments(stitched))
        val disc = media.replace("#EXT-X-TWITCH-PREFETCH:https://cdn.example/102.ts", "#EXT-X-DISCONTINUITY\n#EXT-X-TWITCH-PREFETCH:https://cdn.example/102.ts")
        assertEquals(disc, LowLatencyPlaylist.addPrefetchSegments(disc))
        val noPrefetch = media.lines().filterNot { "PREFETCH" in it }.joinToString("\n")
        assertEquals(noPrefetch, LowLatencyPlaylist.addPrefetchSegments(noPrefetch))
    }

    @Test fun `Twitch's six second target duration comes down to the real segment length`() {
        val out = LowLatencyPlaylist.tightenTargetDuration(media)
        assertTrue(out.contains("#EXT-X-TARGETDURATION:2\n"))
        assertFalse(out.contains("TARGETDURATION:6"))
        // With the prefetch segments added it stays at 2 as well.
        assertTrue(LowLatencyPlaylist.tightenTargetDuration(LowLatencyPlaylist.addPrefetchSegments(media)).contains("#EXT-X-TARGETDURATION:2\n"))
        // Never raised, and left alone without segments.
        val honest = media.replace("TARGETDURATION:6", "TARGETDURATION:2")
        assertEquals(honest, LowLatencyPlaylist.tightenTargetDuration(honest))
        val master = "#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=1\nhttps://x/a.m3u8\n"
        assertEquals(master, LowLatencyPlaylist.tightenTargetDuration(master))
    }

    // ---- VariantFilter -----------------------------------------------------------------------------------------

    private val master = """
        #EXTM3U
        #EXT-X-TWITCH-INFO:NODE="x",SERVER-TIME="1732400000.00"
        #EXT-X-MEDIA:TYPE=VIDEO,GROUP-ID="chunked",NAME="1080p60 (source)",AUTOSELECT=YES,DEFAULT=YES
        #EXT-X-STREAM-INF:BANDWIDTH=8000000,RESOLUTION=1920x1080,CODECS="avc1.64002A,mp4a.40.2",VIDEO="chunked",FRAME-RATE=60.000
        https://edge.example/chunked.m3u8
        #EXT-X-MEDIA:TYPE=VIDEO,GROUP-ID="720p60",NAME="720p60",AUTOSELECT=YES,DEFAULT=YES
        #EXT-X-STREAM-INF:BANDWIDTH=3400000,RESOLUTION=1280x720,CODECS="avc1.4D401F,mp4a.40.2",VIDEO="720p60",FRAME-RATE=60.000
        https://edge.example/720p60.m3u8
        #EXT-X-MEDIA:TYPE=VIDEO,GROUP-ID="160p30",NAME="160p",AUTOSELECT=YES,DEFAULT=YES
        #EXT-X-STREAM-INF:BANDWIDTH=230000,RESOLUTION=284x160,CODECS="avc1.4D401F,mp4a.40.2",VIDEO="160p30",FRAME-RATE=30.000
        https://edge.example/160p30.m3u8
        #EXT-X-MEDIA:TYPE=VIDEO,GROUP-ID="audio_only",NAME="audio_only",AUTOSELECT=NO,DEFAULT=NO
        #EXT-X-STREAM-INF:BANDWIDTH=160000,CODECS="mp4a.40.2",VIDEO="audio_only"
        https://edge.example/audio_only.m3u8
    """.trimIndent()

    @Test fun `audio only keeps just the audio rendition`() {
        val out = VariantFilter.restrict(master, VariantRestriction.AudioOnly)
        assertEquals(listOf("audio_only"), MasterPlaylist.parse(out).map { it.name })
        assertFalse("chunked" in out)
        assertTrue("SERVER-TIME" in out)
    }

    @Test fun `no restriction or nothing matching leaves the playlist alone`() {
        assertEquals(master, VariantFilter.restrict(master, VariantRestriction.None))
        // Lurking keeps every quality listed, so its end needs no reload.
        assertEquals(master, VariantFilter.restrict(master, VariantRestriction.LowestVideo))
        val noAudio = master.substringBefore("#EXT-X-MEDIA:TYPE=VIDEO,GROUP-ID=\"audio_only\"").trimEnd()
        assertEquals(noAudio, VariantFilter.restrict(noAudio, VariantRestriction.AudioOnly))
    }

    @Test fun `a master playlist says once that segments start with a keyframe`() {
        val master = "#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=1\nhttps://a/b.m3u8\n"
        val marked = LowLatencyPlaylist.markIndependentSegments(master)
        assertEquals("#EXTM3U\n#EXT-X-INDEPENDENT-SEGMENTS\n#EXT-X-STREAM-INF:BANDWIDTH=1\nhttps://a/b.m3u8\n", marked)
        assertEquals(marked, LowLatencyPlaylist.markIndependentSegments(marked))
        assertEquals("not a playlist", LowLatencyPlaylist.markIndependentSegments("not a playlist"))
    }
}
