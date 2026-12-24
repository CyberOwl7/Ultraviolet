package app.ultraviolet.twitch

import app.ultraviolet.twitch.playback.LineUpJumps
import app.ultraviolet.twitch.playback.StreamLineUp
import app.ultraviolet.twitch.playback.StreamLineUp.Stream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StreamLineUpTest {
    @Test fun `all play as far behind live as the slowest needs`() {
        assertEquals(mapOf("a" to 3_500L, "b" to 3_500L), StreamLineUp.aims(listOf(Stream("a", 1_500), Stream("b", 3_500))))
        assertEquals(emptyMap<String, Long>(), StreamLineUp.aims(emptyList()))
    }

    @Test fun `a delay keeps its distance, and nobody gets closer to live than it can hold`() {
        // a shows the event 4 s before b: it waits.
        assertEquals(mapOf("a" to 6_000L, "b" to 2_000L), StreamLineUp.aims(listOf(Stream("a", 1_500, delayMs = 4_000), Stream("b", 2_000))))
        // "Earlier" for one is "later" for the others.
        assertEquals(mapOf("a" to 1_500L, "b" to 5_500L), StreamLineUp.aims(listOf(Stream("a", 1_500, delayMs = -4_000), Stream("b", 2_000))))
    }

    @Test fun `none plays further back than its playlist holds`() {
        val streams = listOf(Stream("a", 1_500, delayMs = 8_000, capMs = StreamLineUp.cap(12_000)), Stream("b", 2_000))
        assertEquals(6_000L, StreamLineUp.aims(streams)["a"])
        assertFalse(StreamLineUp.reachable(streams))
        assertTrue(StreamLineUp.reachable(listOf(Stream("a", 1_500, delayMs = 4_000), Stream("b", 2_000))))
        // Its own latency is allowed whatever the window says.
        assertEquals(3_000L, StreamLineUp.aims(listOf(Stream("a", 3_000, capMs = 0)))["a"])
        assertEquals(StreamLineUp.MAX_BEHIND_MS, StreamLineUp.cap(null))
    }

    @Test fun `delays move in half seconds and stay in range`() {
        var d = emptyMap<String, Long>()
        repeat(3) { d = StreamLineUp.nudged(d, "a", StreamLineUp.STEP_MS) }
        assertEquals(mapOf("a" to 1_500L), d)
        repeat(3) { d = StreamLineUp.nudged(d, "a", -StreamLineUp.STEP_MS) }
        assertEquals(emptyMap<String, Long>(), d)
        assertEquals(StreamLineUp.MAX_DELAY_MS, StreamLineUp.nudged(d, "a", 99_000)["a"])
    }

    @Test fun `a change jumps at the first measurement, small differences are left to the speed`() {
        val jumps = LineUpJumps()
        jumps.expect(listOf("a", "b"))
        assertFalse(jumps.check("a", null, 0)) // not measured yet: still waiting
        assertTrue(jumps.check("a", 900, 2_000))
        assertFalse(jumps.check("a", 900, 4_000))
        assertFalse(jumps.check("b", -300, 2_000))
    }

    @Test fun `without a change only a lasting distance jumps, and not again at once`() {
        val jumps = LineUpJumps()
        assertFalse(jumps.check("a", 1_500, 0))
        assertTrue(jumps.check("a", 1_500, 2_000))
        assertFalse(jumps.check("a", 1_500, 4_000))
        assertFalse(jumps.check("a", 1_500, 6_000))
        assertTrue(jumps.check("a", 1_500, 12_000))
        // One bad reading in between starts the count over.
        val calm = LineUpJumps()
        calm.check("a", 1_500, 0)
        calm.check("a", 100, 2_000)
        assertFalse(calm.check("a", 1_500, 4_000))
    }
}
