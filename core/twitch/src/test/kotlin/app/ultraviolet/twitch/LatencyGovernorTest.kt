package app.ultraviolet.twitch

import app.ultraviolet.twitch.playback.CatchUp
import app.ultraviolet.twitch.playback.CatchUpState
import app.ultraviolet.twitch.playback.LatencyFloor
import app.ultraviolet.twitch.playback.LatencyGovernor
import app.ultraviolet.twitch.playback.LatencyMode
import app.ultraviolet.twitch.playback.LiveSeek
import app.ultraviolet.twitch.playback.StreamTiming
import app.ultraviolet.twitch.playback.TargetChange
import app.ultraviolet.twitch.playback.TargetReason
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LatencyGovernorTest {
    private val prefetch = StreamTiming(segmentMs = 2_000, prefetch = true)
    private val complete = StreamTiming(segmentMs = 2_000, prefetch = false)

    private fun governor(mode: LatencyMode = LatencyMode.Low, tile: Boolean = false, changes: MutableList<TargetChange>? = null) =
        LatencyGovernor(mode, tile) { changes?.add(it) }.also { it.onTiming(prefetch, 0) }

    // ---- Remembered levels and network changes ------------------------------------------------------------------

    @Test fun `a remembered level replaces the start margin, within floor and cap`() {
        val g = governor()
        g.restart(rememberedMs = 1_000)
        g.onTiming(prefetch, 0)
        assertEquals(1_000L, g.targetMs())
        assertEquals(TargetReason.Remembered, g.reason())
        g.restart(rememberedMs = 3_100)
        assertEquals(3_250L, g.targetMs())
        g.restart(rememberedMs = 400)
        assertEquals(1_000L, g.levelMs)
        g.restart(rememberedMs = 60_000)
        assertEquals(5_000L, g.levelMs)
    }

    @Test fun `a remembered start is on probation - trouble soon after doubles the wait for the next step down`() {
        val g = governor()
        g.restart(rememberedMs = 1_000)
        g.onTiming(prefetch, 0)
        g.update(0)
        g.onStall(10_000)
        assertEquals(1_500L, g.targetMs())
        // A normal clean period (2 min) isn't enough any more.
        g.update(10_000 + 130_000)
        assertEquals(1_500L, g.targetMs())
        g.update(10_000 + 250_000)
        assertEquals(1_250L, g.targetMs())
    }

    @Test fun `with adapt off a remembered level is ignored`() {
        val g = governor()
        g.setPreferences(adapt = false, floor = LatencyFloor.Auto, nowMs = 0)
        g.restart(rememberedMs = 3_000)
        assertEquals(TargetReason.Start, g.reason())
        assertEquals(1_000L, g.targetMs())
    }

    @Test fun `a network change without memory steps up and forgets old arrivals`() {
        val g = governor()
        repeat(3) { g.onArrival(300, 1_000L + it) }
        assertEquals(300L, g.edgeLagMs())
        g.onNetworkChange(null, 5_000)
        assertEquals(2_000L, g.targetMs())
        assertEquals(TargetReason.NetworkChange, g.reason())
        assertNull(g.edgeLagMs())
    }

    @Test fun `a network change moves to that network's remembered level, up or down`() {
        val g = governor()
        g.onNetworkChange(2_500, 1_000)
        assertEquals(2_500L, g.targetMs())
        g.onNetworkChange(1_000, 2_000)
        assertEquals(1_000L, g.targetMs())
        assertEquals(TargetReason.NetworkChange, g.reason())
    }

    // ---- Floors -------------------------------------------------------------------------------------------------

    @Test fun `low latency starts half a second above the floor of a prefetch stream`() {
        val g = governor()
        assertEquals(1_000L, g.floorMs())
        assertEquals(1_500L, g.targetMs())
        assertEquals(TargetReason.Start, g.reason())
        assertEquals(TargetReason.Stream, g.floorReason())
    }

    @Test fun `the floor comes from the segment and part timing`() {
        assertEquals(1_000L, prefetch.floorMs(lowLatency = true))
        // Shorter segments: half of them, but never under the absolute minimum.
        assertEquals(StreamTiming.MIN_FLOOR_MS, StreamTiming(1_000, prefetch = true).floorMs(lowLatency = true))
        assertEquals(3_000L, StreamTiming(6_000, prefetch = true).floorMs(lowLatency = true))
        // Only complete segments: 1.75 segments.
        assertEquals(3_500L, complete.floorMs(lowLatency = true))
        assertEquals(3_500L, prefetch.floorMs(lowLatency = false))
        assertEquals(10_500L, StreamTiming(6_000, prefetch = false).floorMs(lowLatency = true))
        // LL-HLS parts: the server's hold-back, else three parts; HOLD-BACK without them.
        assertEquals(1_002L, StreamTiming(2_000, prefetch = false, partTargetMs = 334).floorMs(lowLatency = true))
        assertEquals(1_500L, StreamTiming(2_000, false, partTargetMs = 334, partHoldBackMs = 1_500).floorMs(lowLatency = true))
        assertEquals(6_000L, StreamTiming(2_000, false, holdBackMs = 6_000).floorMs(lowLatency = true))
    }

    @Test fun `stream timing is read from a media playlist`() {
        val twitch = "#EXTM3U\n#EXT-X-TARGETDURATION:6\n#EXTINF:2.000,live\na.ts\n#EXTINF:2.002,live\nb.ts\n" +
            "#EXT-X-TWITCH-PREFETCH:https://x/c.ts\n"
        assertEquals(StreamTiming(2_000, prefetch = true), StreamTiming.parse(twitch))
        val ll = "#EXTM3U\n#EXT-X-SERVER-CONTROL:CAN-BLOCK-RELOAD=YES,PART-HOLD-BACK=1.0,HOLD-BACK=6.0\n" +
            "#EXT-X-PART-INF:PART-TARGET=0.33334\n#EXTINF:4.0,\na.ts\n"
        val parsed = StreamTiming.parse(ll)!!
        assertEquals(4_000L, parsed.segmentMs)
        assertEquals(333L, parsed.partTargetMs)
        assertEquals(1_000L, parsed.partHoldBackMs)
        assertEquals(6_000L, parsed.holdBackMs)
        assertFalse(parsed.prefetch)
        assertNull(StreamTiming.parse("#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=1\nv.m3u8\n"))
    }

    @Test fun `a channel without low latency gets a reachable target`() {
        val g = governor()
        g.onTiming(complete, 1_000)
        assertEquals(3_500L, g.targetMs())
        assertEquals(TargetReason.NoLowLatency, g.floorReason())
        g.onTiming(prefetch, 2_000)
        assertEquals(1_500L, g.targetMs())
    }

    @Test fun `an ad break raises the floor while it lasts`() {
        val g = governor()
        g.onAdBreak(true, 1_000)
        assertEquals(3_500L, g.targetMs())
        assertEquals(TargetReason.AdBreak, g.floorReason())
        // A stall in the break raises the level from the stream's own target, not from the break's floor.
        g.onStall(2_000)
        g.onAdBreak(false, 60_000)
        assertEquals(2_000L, g.targetMs())
    }

    @Test fun `proxies and multi-view tiles get more room, and the user's floor is respected`() {
        val g = governor()
        g.onProxied(true, 0)
        assertEquals(1_500L, g.floorMs())
        assertEquals(TargetReason.Proxy, g.floorReason())
        val tile = governor(tile = true)
        assertEquals(1_500L, tile.floorMs())
        assertEquals(TargetReason.MultiView, tile.floorReason())
        val user = governor()
        user.setPreferences(adapt = true, floor = LatencyFloor.TwoSeconds, nowMs = 0)
        assertEquals(2_000L, user.floorMs())
        assertTrue(user.targetMs() >= 2_000L)
        assertEquals(TargetReason.UserFloor, user.floorReason())
    }

    @Test fun `without adapting only the floors and the mode count`() {
        val g = governor()
        g.setPreferences(adapt = false, floor = LatencyFloor.Auto, nowMs = 0)
        assertEquals(1_000L, g.targetMs())
        g.onStall(1_000)
        g.onArrival(2_000, 2_000)
        assertEquals(1_000L, g.targetMs())
        g.onTiming(complete, 3_000)
        assertEquals(3_500L, g.targetMs())
        // On again: back to the safe start.
        g.onTiming(prefetch, 4_000)
        g.setPreferences(adapt = true, floor = LatencyFloor.Auto, nowMs = 5_000)
        assertEquals(1_500L, g.targetMs())
    }

    // ---- Raising ------------------------------------------------------------------------------------------------

    @Test fun `stalls raise the target in steps, faster when they repeat, up to the cap`() {
        val changes = mutableListOf<TargetChange>()
        val g = governor(changes = changes)
        g.onStall(10_000)
        assertEquals(2_000L, g.targetMs())
        assertEquals(TargetReason.Stall, g.reason())
        assertEquals(TargetChange(1_500, 2_000, TargetReason.Stall, 10_000), g.lastRaise)
        g.onStall(30_000) // again within a minute: two steps
        assertEquals(3_000L, g.targetMs())
        repeat(10) { g.onStall(40_000L + it * 1_000) }
        assertEquals(5_000L, g.targetMs()) // the cap
        assertTrue(changes.all { it.raised })
        assertEquals(5_000L, changes.last().toMs)
    }

    @Test fun `normal mode starts at six seconds and steps a second at a time`() {
        val g = governor(LatencyMode.Normal)
        assertEquals(6_000L, g.targetMs())
        g.onStall(0)
        assertEquals(7_000L, g.targetMs())
        repeat(10) { g.onStall(1_000L + it) }
        assertEquals(10_000L, g.targetMs())
    }

    @Test fun `late segment arrivals raise the target before anything stalls`() {
        val g = governor()
        g.onArrival(300, 1_000)
        g.onArrival(400, 3_000)
        assertEquals(1_500L, g.targetMs()) // 0.4 + 0.4 safety fits
        g.onArrival(1_200, 5_000) // 1.2 + 0.4 = 1.6 -> 1.75 (rounded up to a quarter second)
        assertEquals(1_750L, g.targetMs())
        assertEquals(TargetReason.Arrivals, g.reason())
        assertEquals(400L, g.edgeLagMs())
        assertEquals(1_350L, g.headroomMs())
        // Nonsense measurements (a broken clock) are ignored.
        g.onArrival(60_000, 6_000)
        assertEquals(1_750L, g.targetMs())
    }

    @Test fun `a connection slower than the stream raises it once it lasts`() {
        val g = governor()
        g.onThroughput(estimateBps = 3_000_000, bitrateBps = 6_000_000, nowMs = 0)
        g.onThroughput(3_000_000, 6_000_000, 4_000)
        assertEquals(1_500L, g.targetMs())
        g.onThroughput(3_000_000, 6_000_000, 5_000)
        assertEquals(2_000L, g.targetMs())
        assertEquals(TargetReason.SlowConnection, g.reason())
        // Not again right away.
        g.onThroughput(3_000_000, 6_000_000, 11_000)
        assertEquals(2_000L, g.targetMs())
        // Unknown bitrate (audio only, nothing playing): nothing.
        g.onThroughput(3_000_000, null, 60_000)
        assertEquals(2_000L, g.targetMs())
    }

    @Test fun `the buffer running almost dry twice in a minute raises it`() {
        val g = governor()
        g.onBuffer(80, 1_000)
        g.onBuffer(50, 1_100) // the same episode
        g.onBuffer(600, 2_000)
        assertEquals(1_500L, g.targetMs())
        g.onBuffer(90, 20_000)
        assertEquals(2_000L, g.targetMs())
        assertEquals(TargetReason.ThinBuffer, g.reason())
        // Once in a while is fine.
        val h = governor()
        h.onBuffer(80, 0)
        h.onBuffer(600, 1_000)
        h.onBuffer(80, 70_000)
        assertEquals(1_500L, h.targetMs())
    }

    // ---- Lowering -----------------------------------------------------------------------------------------------

    @Test fun `it comes down slowly after clean stretches, never below the floor`() {
        val g = governor()
        g.update(0) // the clean period starts
        g.update(119_000)
        assertEquals(1_500L, g.targetMs())
        g.update(120_000)
        assertEquals(1_250L, g.targetMs())
        assertEquals(TargetReason.Lowered, g.reason())
        g.update(240_000)
        assertEquals(1_000L, g.targetMs())
        g.update(500_000)
        assertEquals(1_000L, g.targetMs())
    }

    @Test fun `a lowered target that fails makes the next step down wait twice as long`() {
        val g = governor()
        g.update(0)
        g.update(120_000)
        assertEquals(1_250L, g.targetMs())
        g.onStall(150_000) // within the probation after the step down
        assertEquals(1_750L, g.targetMs())
        g.update(150_000 + 120_000)
        assertEquals(1_750L, g.targetMs()) // the clean period is 4 min now
        g.update(150_000 + 240_000)
        assertEquals(1_500L, g.targetMs())
    }

    @Test fun `it doesn't come down below what recent arrivals need or while the connection is tight`() {
        val g = governor()
        g.update(1_000)
        g.onArrival(1_000, 100_000) // needs 1.4 -> 1.5
        g.update(121_000)
        assertEquals(1_500L, g.targetMs())
        // Once that arrival is more than two minutes old, the next clean period may lower it.
        g.update(241_000)
        assertEquals(1_250L, g.targetMs())
        val t = governor()
        t.onThroughput(6_500_000, 6_000_000, 0) // under 1.2x: tight
        t.update(0)
        t.update(300_000)
        assertEquals(1_500L, t.targetMs())
    }

    @Test fun `a new session starts over`() {
        val g = governor()
        g.onStall(0)
        g.onStall(1_000)
        g.restart()
        assertEquals(1_500L, g.targetMs())
        assertNull(g.lastRaise)
        g.configure(LatencyMode.Normal)
        assertEquals(6_000L, g.targetMs())
    }

    // ---- CatchUp under the governor -----------------------------------------------------------------------------

    @Test fun `closer to live than a raised target it holds back gently until the buffer is there`() {
        val c = CatchUp(LatencyMode.Low, 1.15f)
        c.target = 2_000
        val d = c.update(liveOffsetMs = 1_000, bufferedMs = 900, nowMs = 0)
        assertEquals(CatchUpState.HoldingBack, d.state)
        assertTrue("got ${d.speed}", d.speed < 1f && d.speed >= CatchUp.MIN_EASE_SPEED)
        // Within the stop distance: normal speed again.
        assertEquals(1f, c.update(1_960, 900, 1_000).desiredSpeed)
    }

    @Test fun `no catching up right after a stall`() {
        val c = CatchUp(LatencyMode.Low, 1.15f)
        c.onStall(0)
        assertTrue(c.coolingDown(1_000))
        assertEquals(1f, c.update(3_000, 2_000, 1_000).desiredSpeed)
        assertEquals(1f, c.update(3_000, 2_000, 9_000).desiredSpeed)
        assertTrue(c.update(3_000, 2_000, LatencyMode.Low.stallCooldownMs + 1).desiredSpeed > 1f)
    }

    @Test fun `catching up stops at the target at once, never past it`() {
        val c = CatchUp(LatencyMode.Low, 1.25f)
        for (t in 0..6) c.update(3_000, 2_000, t * 500L)
        assertEquals(1.25f, c.update(3_000, 2_000, 3_500).speed)
        // 10 ms later it is at the target: no gliding down from 1.25 past it.
        assertEquals(1f, c.update(1_000, 2_000, 3_510).speed)
    }

    @Test fun `buffer thresholds grow with the headroom of a raised target`() {
        val c = CatchUp(LatencyMode.Low, 1.25f)
        c.headroomMs = 2_000
        assertEquals(1_000L, c.minBufferToSpeedUpMs())
        assertEquals(1_000L, c.easeStopBufferMs())
        assertEquals(500L, c.easeStartBufferMs())
        assertEquals(1f, c.update(5_000, 800, 0).desiredSpeed) // 0.8 s isn't enough to speed up any more
        // The startup skip keeps the bigger buffer too.
        c.target = 2_000
        assertEquals(1_000L, c.startupSkipMs(liveOffsetMs = 4_000, bufferedMs = 2_000))
    }

    @Test fun `a buffer that keeps falling eases before it is thin`() {
        val c = CatchUp(LatencyMode.Low, 1.15f)
        var d = c.update(1_000, 1_000, 0)
        for (step in 1..8) d = c.update(1_000, 1_000 - step * 75L, step * 250L)
        // 0.4 s left, falling 0.6 s every 2 s: it slows down now.
        assertEquals(CatchUpState.Easing, d.state)
        // A level buffer (or a seek that cut it) is no trend.
        val s = CatchUp(LatencyMode.Low, 1.15f)
        s.update(1_000, 1_000, 0)
        s.update(1_000, 1_000, 1_000)
        s.onSeek()
        assertEquals(CatchUpState.Steady, s.update(1_000, 400, 2_000).state)
    }

    // ---- Helpers ------------------------------------------------------------------------------------------------

    @Test fun `arrival lag only counts segments loaded at the live edge`() {
        // Requested while being made, done 0.4 s after its end.
        assertEquals(400L, LatencyGovernor.arrivalLagMs(segmentEndProgramMs = 10_000, requestedAtMs = 8_100, completedAtMs = 10_400))
        // Already complete when requested: says nothing about the live edge.
        assertNull(LatencyGovernor.arrivalLagMs(segmentEndProgramMs = 10_000, requestedAtMs = 12_000, completedAtMs = 12_300))
    }

    @Test fun `a seek to the target lands that far behind live, inside the window`() {
        assertEquals(7_000L, LiveSeek.positionMs(nowMs = 110_000, windowStartMs = 100_000, durationMs = 9_000, targetMs = 3_000))
        assertEquals(9_000L, LiveSeek.positionMs(nowMs = 110_000, windowStartMs = 100_000, durationMs = 9_000, targetMs = 500))
        assertEquals(0L, LiveSeek.positionMs(nowMs = 110_000, windowStartMs = 100_000, durationMs = 9_000, targetMs = 30_000))
        assertNull(LiveSeek.positionMs(nowMs = 110_000, windowStartMs = null, durationMs = 9_000, targetMs = 3_000))
    }

    @Test fun `proxied streams are told apart from Twitch's own`() {
        assertFalse(StreamTiming.isProxied("https://usher.ttvnw.net/api/channel/hls/x.m3u8?token=1"))
        assertFalse(StreamTiming.isProxied("https://video-weaver.fra05.hls.ttvnw.net/v1/playlist/a.m3u8"))
        assertTrue(StreamTiming.isProxied("https://proxy.example.org/live/x"))
        assertFalse(StreamTiming.isProxied("not a url"))
    }
}
