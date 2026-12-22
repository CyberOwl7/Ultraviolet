package app.ultraviolet.streaks

import org.junit.Assert.assertEquals
import org.junit.Test

class PlayedTimeTest {
    @Test fun `counts only the time played, and tells once`() {
        val time = PlayedTime<String>(goalMs = 10)
        assertEquals(emptyList<String>(), time.add(listOf("a", "b"), 5))
        // b is paused: only a gets there.
        assertEquals(listOf("a"), time.add(listOf("a"), 5))
        assertEquals(emptyList<String>(), time.add(listOf("a"), 5))
        assertEquals(listOf("b"), time.add(listOf("a", "b"), 5))
    }

    @Test fun `a player closed and opened again starts over`() {
        val time = PlayedTime<String>(goalMs = 10)
        time.add(listOf("a"), 9)
        time.keep(emptyList())
        assertEquals(emptyList<String>(), time.add(listOf("a"), 5))
    }
}
