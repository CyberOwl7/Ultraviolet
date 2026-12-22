package app.ultraviolet.streaks

import app.ultraviolet.streaks.LurkRetry.Step
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LurkRetryTest {
    private val tick = 1_000L

    /** Stays in an error while online until something other than waiting is due; how long that took with it. */
    private fun LurkRetry.next(): Pair<Step, Long> {
        var waited = 0L
        while (true) {
            val step = onError(online = true, tick)
            if (step != Step.Wait) return step to waited
            waited += tick
        }
    }

    @Test fun `errors in a row are retried with growing pauses, then given up`() {
        val retry = LurkRetry()
        assertEquals(Step.Prepare to 0L, retry.next())
        assertEquals(Step.Reload to 5_000L, retry.next())
        assertEquals(Step.Reload to 15_000L, retry.next())
        assertEquals(Step.Reload to 30_000L, retry.next())
        assertEquals(Step.Reload to 60_000L, retry.next())
        assertEquals(Step.GiveUp to 0L, retry.next())
        assertFalse(retry.wasOffline)
    }

    @Test fun `a lost connection is waited out and counts for nothing`() {
        val retry = LurkRetry()
        repeat(600) { assertEquals(Step.Wait, retry.onError(online = false, tick)) }
        assertTrue(retry.wasOffline)
        assertEquals(Step.Prepare to 0L, retry.next())
    }

    @Test fun `playing on for a minute starts the count over`() {
        val retry = LurkRetry()
        repeat(4) { retry.next() }
        repeat(60) { retry.onPlayed(tick) }
        assertEquals(Step.Prepare to 0L, retry.next())
    }

    @Test fun `playing only a moment between errors does not`() {
        val retry = LurkRetry()
        repeat(LurkRetry.PAUSES_MS.size) {
            retry.next()
            repeat(20) { retry.onPlayed(tick) }
        }
        assertEquals(Step.GiveUp, retry.next().first)
    }

    @Test fun `a stall without a network is noted`() {
        val retry = LurkRetry()
        retry.onStalled(online = true)
        assertFalse(retry.wasOffline)
        retry.onStalled(online = false)
        assertTrue(retry.wasOffline)
    }
}
