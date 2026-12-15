package app.ultraviolet.notify

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class QuietHoursTest {
    private fun at(h: Int, m: Int = 0) = h * 60 + m

    @Test fun `window across midnight`() {
        assertTrue(QuietHours.contains(at(22), at(7), at(23, 30)))
        assertTrue(QuietHours.contains(at(22), at(7), at(0)))
        assertTrue(QuietHours.contains(at(22), at(7), at(6, 59)))
        assertFalse(QuietHours.contains(at(22), at(7), at(7)))
        assertFalse(QuietHours.contains(at(22), at(7), at(12)))
        assertTrue(QuietHours.contains(at(22), at(7), at(22)))
    }

    @Test fun `window within a day`() {
        assertTrue(QuietHours.contains(at(9), at(17), at(12)))
        assertFalse(QuietHours.contains(at(9), at(17), at(17)))
        assertFalse(QuietHours.contains(at(9), at(17), at(8, 59)))
    }

    @Test fun `same start and end is never quiet`() {
        assertFalse(QuietHours.contains(at(8), at(8), at(8)))
    }

    @Test fun `formats as 24 hour time`() {
        assertEquals("07:05", QuietHours.format(at(7, 5)))
        assertEquals("22:00", QuietHours.format(at(22)))
    }

    @Test fun `default interval favours battery and is a valid choice`() {
        assertTrue(NotifyPrefs.DEFAULT_INTERVAL in NotifyPrefs.INTERVALS)
        assertTrue(NotifyPrefs.INTERVALS.min() >= 15) // WorkManager's minimum for periodic work
        assertTrue(NotifyPrefs.DEFAULT_INTERVAL > 15)
    }
}
