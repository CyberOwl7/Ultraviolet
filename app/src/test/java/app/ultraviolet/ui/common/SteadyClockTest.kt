package app.ultraviolet.ui.common

import org.junit.Assert.assertEquals
import org.junit.Test

class SteadyClockTest {
    private fun ms(n: Long) = n * 1_000_000L

    @Test
    fun followsRegularFrames() {
        val clock = SteadyClock(ms(34))
        assertEquals(0L, clock.tick(ms(1_000)))
        assertEquals(ms(16), clock.tick(ms(1_016)))
        assertEquals(ms(32), clock.tick(ms(1_032)))
    }

    @Test
    fun aLateFrameHoldsItUpInsteadOfSkipping() {
        val clock = SteadyClock(ms(34))
        clock.tick(ms(1_000))
        assertEquals(ms(34), clock.tick(ms(1_300))) // the screen under it took 300 ms to build
        assertEquals(ms(50), clock.tick(ms(1_316)))
    }

    @Test
    fun neverRunsBackwards() {
        val clock = SteadyClock(ms(34))
        clock.tick(ms(1_000))
        assertEquals(ms(10), clock.tick(ms(1_010)))
        assertEquals(ms(10), clock.tick(ms(1_005)))
    }
}
