package app.ultraviolet.streaks

import org.junit.Assert.assertEquals
import org.junit.Test

class RestingStreamsTest {
    @Test
    fun aStreamRestsUntilItsTime() {
        val stored = RestingStreams.add(emptySet(), "1", until = 100, now = 0)
        assertEquals(setOf("1"), RestingStreams.now(stored, 99))
        assertEquals(emptySet<String>(), RestingStreams.now(stored, 100))
        assertEquals(emptySet<String>(), RestingStreams.now(setOf("odd", "1:x"), 0))
    }

    @Test
    fun stoppedAgainRestsAnewAndOldOnesGo() {
        val two = RestingStreams.add(RestingStreams.add(emptySet(), "1", 100, 0), "2", 150, 50)
        assertEquals(setOf("1:200", "2:150"), RestingStreams.add(two, "1", 200, 60))
        assertEquals(setOf("3:300"), RestingStreams.add(two, "3", 300, 180))
    }
}
