package app.ultraviolet.twitch

import app.ultraviolet.twitch.playback.StallAction
import app.ultraviolet.twitch.playback.StallWatchdog
import org.junit.Assert.assertEquals
import org.junit.Test

class StallWatchdogTest {
    /** Checks every [StallWatchdog.CHECK_MS] from [fromMs] for [forMs]; the first action that isn't None, with its time. */
    private fun StallWatchdog.run(
        fromMs: Long,
        forMs: Long,
        position: Long,
        buffered: (Long) -> Long,
        shouldPlay: Boolean = true,
    ): Pair<StallAction, Long>? {
        var t = fromMs
        while (t <= fromMs + forMs) {
            val a = check(shouldPlay, isPlaying = false, positionMs = position, bufferedPositionMs = buffered(t), nowMs = t)
            if (a != StallAction.None) return a to t
            t += StallWatchdog.CHECK_MS
        }
        return null
    }

    @Test fun `stuck with media buffered is nudged quickly`() {
        val (action, at) = StallWatchdog().run(0, 10_000, position = 5_000, buffered = { 8_000 })!!
        assertEquals(StallAction.Nudge, action)
        assertEquals(true, at <= StallWatchdog.NUDGE_AFTER_MS + StallWatchdog.CHECK_MS)
    }

    @Test fun `nothing arriving jumps to live`() {
        val (action, at) = StallWatchdog().run(0, 10_000, position = 5_000, buffered = { 5_200 })!!
        assertEquals(StallAction.JumpToLive, action)
        assertEquals(true, at >= StallWatchdog.JUMP_AFTER_MS)
    }

    @Test fun `slow but loading is left alone until the limit`() {
        // 100 ms more every check: below the nudge buffer for a while, never starving.
        val w = StallWatchdog()
        val result = w.run(0, 20_000, position = 5_000, buffered = { t -> 5_000 + minOf(t / 10, 900) + (t / 500) })
        val (action, at) = result!!
        assertEquals(StallAction.Restart, action)
        assertEquals(true, at >= StallWatchdog.SLOW_LIMIT_MS)
    }

    @Test fun `playing, moving or not wanted is never touched`() {
        val w = StallWatchdog()
        var t = 0L
        repeat(100) {
            assertEquals(StallAction.None, w.check(true, isPlaying = true, positionMs = 1, bufferedPositionMs = 1, nowMs = t))
            assertEquals(StallAction.None, w.check(false, isPlaying = false, positionMs = 1, bufferedPositionMs = 1, nowMs = t))
            t += StallWatchdog.CHECK_MS
        }
        var position = 0L
        repeat(100) {
            position += 400
            assertEquals(StallAction.None, w.check(true, isPlaying = false, positionMs = position, bufferedPositionMs = 0, nowMs = t))
            t += StallWatchdog.CHECK_MS
        }
    }

    @Test fun `a fix that didn't hold escalates, and fixes are spaced out`() {
        val w = StallWatchdog()
        val (first, at) = w.run(0, 10_000, position = 5_000, buffered = { 8_000 })!!
        assertEquals(StallAction.Nudge, first)
        w.reset()
        val (second, at2) = w.run(at + StallWatchdog.CHECK_MS, 20_000, position = 5_000, buffered = { 8_000 })!!
        assertEquals(StallAction.JumpToLive, second)
        assertEquals(true, at2 - at >= StallWatchdog.MIN_REPEAT_MS)
        w.reset()
        val (third, _) = w.run(at2 + StallWatchdog.CHECK_MS, 20_000, position = 5_000, buffered = { 8_000 })!!
        assertEquals(StallAction.Restart, third)
        // Long after: back to the smallest fix.
        w.reset()
        val (later, _) = w.run(200_000, 10_000, position = 5_000, buffered = { 8_000 })!!
        assertEquals(StallAction.Nudge, later)
    }
}
