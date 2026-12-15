package app.ultraviolet.playback

import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Timeline
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.LoadControl
import androidx.media3.exoplayer.analytics.PlayerId
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.SinglePeriodTimeline
import app.ultraviolet.twitch.playback.BufferPolicy
import app.ultraviolet.twitch.playback.LatencyMode
import app.ultraviolet.twitch.playback.ServerClock
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The load control and the speed control together: a stall raises the target, and the restart waits for more. */
@UnstableApi
class GovernedLoadControlTest {
    private val timeline: Timeline = SinglePeriodTimeline(10_000_000, true, true, false, null, MediaItem.Builder().setMediaId("x").build())

    private fun params(bufferedMs: Long, rebuffering: Boolean, live: Boolean = true) = LoadControl.Parameters(
        PlayerId.UNSET, timeline, MediaSource.MediaPeriodId(timeline.getUidOfPeriod(0)), 0, bufferedMs * 1_000, 1f, true,
        rebuffering, if (live) 1_000_000 else C.TIME_UNSET, C.TIME_UNSET,
    )

    @Test fun `after a stall it waits for the headroom of the raised target`() {
        val speed = LiveSpeedControl(ServerClock()) {}
        speed.configure(LatencyMode.Low, 1.15f)
        val control = GovernedLoadControl(BufferPolicy.MAIN) { afterRebuffer -> speed.startThresholdMs(BufferPolicy.MAIN, afterRebuffer) }
        control.onPrepared(PlayerId.UNSET)
        // Start: 1.5 s target, half of it.
        assertEquals(1_500L, speed.targetMs())
        assertFalse(control.shouldStartPlayback(params(700, rebuffering = false)))
        assertTrue(control.shouldStartPlayback(params(760, rebuffering = false)))
        // A stall: 2 s target, and two thirds of it before playing on (the delivery delay isn't measured yet).
        speed.notifyRebuffer()
        assertEquals(2_000L, speed.targetMs())
        assertFalse(control.shouldStartPlayback(params(1_000, rebuffering = true)))
        assertTrue(control.shouldStartPlayback(params(1_340, rebuffering = true)))
        // Media3 now asks for the governor's target (Twitch's clock, no correction measured here).
        assertEquals(2_000_000L, speed.targetLiveOffsetUs)
    }

    @Test fun `a stall during an ad break waited out on purpose doesn't move the target`() {
        val speed = LiveSpeedControl(ServerClock()) {}
        speed.ignoreStalls = true
        speed.notifyRebuffer()
        assertEquals(1_500L, speed.targetMs())
        assertEquals(1, speed.stalls)
    }

    @Test fun `vod and other non-live media keep Media3's own rule`() {
        val control = GovernedLoadControl(BufferPolicy.MAIN) { error("not for live") }
        control.onPrepared(PlayerId.UNSET)
        assertFalse(control.shouldStartPlayback(params(900, rebuffering = false, live = false)))
        assertTrue(control.shouldStartPlayback(params(1_000, rebuffering = false, live = false)))
    }
}
