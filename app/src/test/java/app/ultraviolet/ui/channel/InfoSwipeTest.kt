package app.ultraviolet.ui.channel

import app.ultraviolet.ui.channel.InfoSwipe.Target
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlinx.coroutines.CoroutineScope
import kotlin.coroutines.EmptyCoroutineContext

class InfoSwipeTest {
    private val fling = 1000f

    @Test fun `settles at the nearer end without a flick`() {
        assertTrue(InfoSwipe.settle(0.6f, 0f, fling))
        assertTrue(InfoSwipe.settle(0.5f, 200f, fling))
        assertFalse(InfoSwipe.settle(0.49f, -200f, fling))
    }

    @Test fun `a flick decides the direction`() {
        assertTrue(InfoSwipe.settle(0.1f, 1000f, fling))
        assertFalse(InfoSwipe.settle(0.9f, -1500f, fling))
    }

    @Test fun `swipe up on the player hides shown info, and does nothing when it is hidden`() {
        assertEquals(Target.Info, InfoSwipe.target(-5f, infoFraction = 1f, canMinimize = true))
        assertEquals(Target.Info, InfoSwipe.target(-5f, infoFraction = 0.3f, canMinimize = true))
        assertEquals(Target.None, InfoSwipe.target(-5f, infoFraction = 0f, canMinimize = true))
        assertEquals(Target.None, InfoSwipe.target(-5f, infoFraction = null, canMinimize = true))
    }

    @Test fun `swipe down minimizes whether the info is shown or hidden`() {
        assertEquals(Target.Minimize, InfoSwipe.target(5f, infoFraction = 0f, canMinimize = true))
        assertEquals(Target.Minimize, InfoSwipe.target(5f, infoFraction = 0.99f, canMinimize = true))
        assertEquals(Target.Minimize, InfoSwipe.target(5f, infoFraction = 1f, canMinimize = true))
        assertEquals(Target.None, InfoSwipe.target(5f, infoFraction = 1f, canMinimize = false))
        // Can't minimise (no video yet): down shows hidden info instead.
        assertEquals(Target.Info, InfoSwipe.target(5f, infoFraction = 0f, canMinimize = false))
        // No info to move (lurk layout): down still minimizes.
        assertEquals(Target.Minimize, InfoSwipe.target(5f, infoFraction = null, canMinimize = true))
    }

    @Test fun `direction is decided only past the slop`() {
        val slop = 8f
        assertNull(InfoSwipe.vertical(3f, 7f, slop))
        assertEquals(true, InfoSwipe.vertical(3f, -9f, slop))
        // Diagonal but mostly sideways: not a vertical swipe (pager, sliders, chips keep it).
        assertEquals(false, InfoSwipe.vertical(12f, 9f, slop))
        assertEquals(false, InfoSwipe.vertical(-9f, 2f, slop))
    }

    @Test fun `the info follows the finger within its range`() {
        val state = StreamInfoState(CoroutineScope(EmptyCoroutineContext), shown = true) {}
        state.range = 200f
        state.dragBy(-50f)
        assertEquals(0.75f, state.fraction, 0.0001f)
        state.dragBy(-500f)
        assertEquals(0f, state.fraction, 0f)
        state.dragBy(1000f)
        assertEquals(1f, state.fraction, 0f)
        // A zero height can't divide by zero.
        state.range = 0f
        state.dragBy(-1f)
        assertEquals(0f, state.fraction, 0f)
    }
}
