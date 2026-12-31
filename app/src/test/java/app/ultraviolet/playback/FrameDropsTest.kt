package app.ultraviolet.playback

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class FrameDropsTest {
    private fun classify(
        streamFps: Float? = 60f, devicePercent: Float? = 0f, loadRatio: Float? = 0.2f, spread: Long? = 300,
        stalls: Int = 0, bandwidth: Long? = 20_000_000, bitrate: Long? = 6_000_000,
    ) = FrameDrops.classify(streamFps, 60f, devicePercent, loadRatio, spread, stalls, bandwidth, bitrate)?.source

    @Test fun `smooth playback has no verdict`() {
        assertNull(classify())
    }

    @Test fun `slow downloads or stalls on a thin connection are the connection`() {
        assertEquals(FrameDropSource.Connection, classify(stalls = 1, loadRatio = 0.9f))
        assertEquals(FrameDropSource.Connection, classify(stalls = 1, loadRatio = 0.6f, bandwidth = 6_500_000))
        // A slow connection makes segments late too: still the connection.
        assertEquals(FrameDropSource.Connection, classify(spread = 4_000, loadRatio = 0.8f))
    }

    @Test fun `quick downloads but late, uneven segments are Twitch`() {
        assertEquals(FrameDropSource.Twitch, classify(spread = 4_000))
        assertEquals(FrameDropSource.Twitch, classify(stalls = 2))
    }

    @Test fun `fewer frames in the stream than announced are the broadcaster`() {
        assertEquals(FrameDropSource.Broadcaster, classify(streamFps = 41f))
        assertEquals(FrameDropSource.Broadcaster, classify(streamFps = 41f, spread = 4_000))
    }

    @Test fun `frames that arrive in time but are dropped here are the phone`() {
        assertEquals(FrameDropSource.Device, classify(devicePercent = 6f))
        assertNull(classify(devicePercent = 0.5f))
    }

    @Test fun `stream frame rate is measured in stream time, so catch-up speed doesn't count`() {
        var t = 0L
        val d = FrameDrops(now = { t })
        var frames = 0L
        var position = 0L
        repeat(10) {
            t += 1_000
            frames += 66 // 60 fps played at 1.1x: 66 frames per wall second...
            position += 1_100 // ...and 1.1 s of stream
            d.onCounters(frames, 0, position)
        }
        assertNull(d.verdict(60f, null, null))
        repeat(10) {
            t += 1_000
            frames += 40
            position += 1_000
            d.onCounters(frames, 0, position)
        }
        assertEquals(FrameDropSource.Broadcaster, d.verdict(60f, null, null)?.source)
        // A seek back or a reload restarting the counters is no measurement.
        d.onCounters(0, 0, 0)
        t += FrameDrops.WINDOW_MS
        assertNull(d.verdict(60f, null, null))
    }

    @Test fun `time out of sight counts no missing frames`() {
        var t = 0L
        val d = FrameDrops(now = { t })
        repeat(10) { t += 1_000; d.onCounters(0, 0, t) } // no frames while the picture isn't decoded
        d.onUnseen()
        repeat(6) { t += 1_000; d.onCounters(it * 60L, 0, t) }
        assertNull(d.verdict(60f, null, null))
    }
}
