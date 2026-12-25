package app.ultraviolet.twitch

import app.ultraviolet.twitch.playback.ChatDelay
import app.ultraviolet.twitch.playback.ChatDelay.Look
import org.junit.Assert.assertEquals
import org.junit.Test

class ChatDelayTest {
    private val delay = ChatDelay()
    private var now = 0L

    /** One look a second later. */
    private fun look(latencyMs: Long?, moving: Boolean = true, paused: Boolean = false, recording: Boolean = false, behind: Long? = null, lowLatency: Boolean? = true): Long {
        now += 1_000
        return delay.update(Look(now, latencyMs, moving, paused, recording, behind, lowLatency))
    }

    /** Late for long enough to be waited for. */
    private fun settle(latencyMs: Long): Long {
        repeat(3) { assertEquals(0L, look(latencyMs)) }
        return look(latencyMs)
    }

    @Test fun `a stream that jumps back to live right after it started isn't waited for`() {
        look(14_000)
        look(14_000)
        assertEquals(0L, look(4_000))
        assertEquals("counted anew", 0L, look(14_000))
    }

    @Test fun `a stream near live has its chat right away`() {
        for (latency in listOf(2_000L, 4_500L, 6_900L)) assertEquals(0L, look(latency))
        assertEquals("8 s are usual without low latency", 0L, look(9_000, lowLatency = false))
    }

    @Test fun `chat waits for as long as the stream is later than usual, until it has caught up`() {
        assertEquals(8_000L, settle(12_000))
        assertEquals("a little less isn't worth a change", 8_000L, look(11_700))
        assertEquals(6_000L, look(10_000))
        assertEquals("still catching up", 2_000L, look(6_000))
        assertEquals(0L, look(5_400))
        assertEquals("doesn't start again for so little", 0L, look(6_000))
    }

    @Test fun `the recording's times are off by what it is behind`() {
        assertEquals(0L, look(4_000))
        assertEquals(17_000L, look(4_000, recording = true, behind = 17_000))
        // The break is over, its last seconds still play.
        assertEquals(17_000L, look(4_000))
        delay.onJump(recording = false)
        assertEquals(0L, look(4_000))
    }

    @Test fun `a jump inside the break stays on the recording`() {
        look(4_000, recording = true, behind = 17_000)
        delay.onJump(recording = true)
        assertEquals(17_000L, look(4_000, recording = true, behind = 17_000))
    }

    @Test fun `without a jump the recording counts as played out after a while`() {
        look(4_000, recording = true, behind = 17_000)
        repeat(12) { assertEquals(17_000L, look(4_000)) }
        assertEquals(0L, look(4_000))
    }

    @Test fun `a stream that starts on the recording has no times at all`() {
        assertEquals(ChatDelay.RECORDING_MS, look(null, recording = true))
    }

    @Test fun `chat waits on while the picture loads, but not for good`() {
        settle(16_000)
        repeat(10) { assertEquals(12_000L, look(null, moving = false)) }
        assertEquals(0L, look(null, moving = false))
        assertEquals(12_000L, settle(16_000))
    }

    @Test fun `nothing waits before the stream plays, or once it is paused`() {
        assertEquals(0L, look(20_000, moving = false))
        assertEquals(16_000L, settle(20_000))
        assertEquals(0L, look(20_000, moving = false, paused = true))
        assertEquals(0L, look(null, moving = false))
    }

    @Test fun `there is a longest wait`() = assertEquals(ChatDelay.MAX_MS, settle(300_000))
}
