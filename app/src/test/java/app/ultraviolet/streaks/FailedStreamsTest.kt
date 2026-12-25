package app.ultraviolet.streaks

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FailedStreamsTest {
    private val minute = 60_000L
    private val streams = FailedStreams()

    /** Fails with the streak to keep as soon as the last pause is over; the pauses in minutes. */
    private fun pausesOf(times: Int, streakToKeep: Boolean = true): List<Long> {
        var now = 0L
        return List(times) {
            assertTrue(streams.paused(now).isEmpty())
            val pause = streams.failed("s", streakToKeep, now)
            assertEquals(setOf("s"), streams.paused(now + pause - 1))
            now += pause
            pause / minute
        }
    }

    @Test fun `a streak to keep is tried again after 5, 10, then every 30 minutes`() {
        assertEquals(listOf(5L, 10L, 30L, 30L), pausesOf(4))
    }

    @Test fun `any other stream waits 30 minutes each time`() {
        assertEquals(listOf(30L, 30L), pausesOf(2, streakToKeep = false))
    }

    @Test fun `streams count apart, and one that played starts over`() {
        streams.failed("s", true, 0)
        assertEquals(5 * minute, streams.failed("other", true, 0))
        streams.forget("s")
        assertEquals(5 * minute, streams.failed("s", true, 0))
    }

    @Test fun `the count survives a restart of the app through the alarm`() {
        streams.restore("s", tries = 1, now = 0)
        assertTrue(streams.paused(0).isEmpty())
        assertEquals(10 * minute, streams.failed("s", true, 0))
        // Still known: the alarm changes nothing.
        streams.restore("s", tries = 1, now = 0)
        assertEquals(30 * minute, streams.failed("s", true, 0))
    }

    @Test fun `old failures are forgotten`() {
        streams.failed("s", true, 0)
        streams.paused(3 * 60 * minute)
        assertEquals(0, streams.tries("s"))
    }
}
