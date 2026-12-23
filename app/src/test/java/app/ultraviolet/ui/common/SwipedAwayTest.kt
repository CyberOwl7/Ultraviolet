package app.ultraviolet.ui.common

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SwipedAwayTest {
    private val fling = 1000f

    @Test fun `goes when dragged far enough to either side`() {
        assertTrue(swipedAway(300f, 0f, 1000, fling))
        assertTrue(swipedAway(-300f, 0f, 1000, fling))
        assertFalse(swipedAway(299f, 0f, 1000, fling))
    }

    @Test fun `a fling outwards takes it, one back keeps it`() {
        assertTrue(swipedAway(40f, 1200f, 1000, fling))
        assertTrue(swipedAway(-40f, -1200f, 1000, fling))
        assertFalse(swipedAway(600f, -1200f, 1000, fling))
    }
}
