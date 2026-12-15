package app.ultraviolet.streaks

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CreatorSupportTest {
    private val day = 24L * 60 * 60 * 1000
    private val first = 1_000_000L

    @Test fun `asked once, about a week after the first use`() {
        assertFalse(CreatorSupport.shouldPrompt(first, prompted = false, enabled = false, now = first + 6 * day))
        assertTrue(CreatorSupport.shouldPrompt(first, prompted = false, enabled = false, now = first + 7 * day))
        assertFalse(CreatorSupport.shouldPrompt(first, prompted = true, enabled = false, now = first + 30 * day))
    }

    @Test fun `not asked when already on or the first use is unknown`() {
        assertFalse(CreatorSupport.shouldPrompt(first, prompted = false, enabled = true, now = first + 8 * day))
        assertFalse(CreatorSupport.shouldPrompt(0L, prompted = false, enabled = false, now = first + 8 * day))
    }
}
