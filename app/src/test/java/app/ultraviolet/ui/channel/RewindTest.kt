package app.ultraviolet.ui.channel

import org.junit.Assert.assertEquals
import org.junit.Test

class RewindTest {
    private val created = 1_000_000L
    private val now = created + 3_600_000L // an hour in

    @Test fun `minutes back from now`() {
        assertEquals(3_600 - 300, Rewind.startSeconds(created, 5, now))
    }

    @Test fun `from the start`() {
        assertEquals(0, Rewind.startSeconds(created, null, now))
    }

    @Test fun `never before the start`() {
        assertEquals(0, Rewind.startSeconds(created, 90, now))
    }
}
