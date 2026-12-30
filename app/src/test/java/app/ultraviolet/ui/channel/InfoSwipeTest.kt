package app.ultraviolet.ui.channel

import app.ultraviolet.settings.PanelFolds
import app.ultraviolet.settings.FoldStart
import app.ultraviolet.settings.FoldPart
import app.ultraviolet.ui.channel.InfoSwipe.Target
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import androidx.compose.runtime.MonotonicFrameClock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest

class InfoSwipeTest {
    private val fling = 1000f

    /** Already cancelled, so nothing is animated: a test has no frame clock, and only where a part settles counts here. */
    private val stopped = CoroutineScope(Job().apply { cancel() })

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

    private fun part(shown: Boolean, height: Float) = FoldState(stopped, shown) {}.also { it.range = height }

    @Test fun `the info follows the finger within its range`() {
        val info = part(shown = true, height = 200f)
        val drag = FoldDrag(info, null, notch = 20f)
        drag.start()
        drag.dragBy(-50f)
        assertEquals(0.75f, info.fraction, 0.0001f)
        drag.dragBy(-500f)
        assertEquals(0f, info.fraction, 0f)
        // Back at once, without the way the finger went too far.
        drag.dragBy(50f)
        assertEquals(0.25f, info.fraction, 0.0001f)
        // Nothing in it: it stays as it is.
        info.range = 0f
        drag.start()
        drag.dragBy(-10f)
        assertEquals(0.25f, info.fraction, 0.0001f)
        assertNull(drag.most)
    }

    @Test fun `a swipe that goes on takes the other part as well`() {
        val info = part(shown = true, height = 100f)
        val bars = part(shown = true, height = 50f)
        val drag = FoldDrag(info, bars, notch = 20f)
        drag.start()
        drag.dragBy(-110f) // the info is gone, the finger rests in between
        assertEquals(0f, info.fraction, 0f)
        assertEquals(1f, bars.fraction, 0f)
        drag.dragBy(-35f)
        assertEquals(0.5f, bars.fraction, 0.0001f)
        drag.dragBy(-100f)
        assertEquals(0f, bars.fraction, 0f)
        // The same finger back down: the bars first, then the info.
        drag.dragBy(50f)
        assertEquals(1f, bars.fraction, 0.0001f)
        assertEquals(0f, info.fraction, 0.0001f)
        drag.dragBy(70f)
        assertEquals(0.5f, info.fraction, 0.0001f)
    }

    @Test fun `both come back in two steps, the part at hand first`() {
        val info = part(shown = false, height = 100f)
        val bars = part(shown = false, height = 50f)
        val drag = FoldDrag(info, bars, notch = 20f)
        assertEquals(0f, drag.most!!, 0f)
        drag.start()
        drag.dragBy(100f)
        assertEquals(1f, info.fraction, 0f)
        assertEquals(0f, bars.fraction, 0f)
        drag.dragBy(70f)
        assertEquals(1f, bars.fraction, 0f)
    }

    @Test fun `with the first part folded already, the other one moves at once`() {
        val info = part(shown = false, height = 100f)
        val bars = part(shown = true, height = 50f)
        FoldDrag(info, bars, notch = 20f).run { start(); dragBy(-25f) }
        assertEquals(0f, info.fraction, 0f)
        assertEquals(0.5f, bars.fraction, 0.0001f)
        // No bars now: only the info counts.
        bars.range = 0f
        assertEquals(0f, FoldDrag(info, bars, notch = 20f).most!!, 0f)
    }

    @Test fun `a flick folds only the part the finger was on`() {
        val settled = ArrayList<String>()
        fun named(name: String, height: Float) = FoldState(stopped, true) { settled += "$name $it" }.also { it.range = height }
        val drag = FoldDrag(named("info", 100f), named("bars", 50f), notch = 20f)
        drag.start()
        drag.dragBy(-30f)
        drag.settle(-3000f, fling)
        assertEquals(listOf("info false"), settled)
        settled.clear()
        // On to the bars and flicked back down: they come back, the info stays folded.
        val second = FoldDrag(named("info", 100f), named("bars", 50f), notch = 20f)
        second.start()
        second.dragBy(-140f)
        second.settle(3000f, fling)
        assertEquals(listOf("bars true", "info false"), settled)
    }

    /** Frames in the test's own time. */
    @OptIn(ExperimentalCoroutinesApi::class)
    private class Frames(private val test: TestScope) : MonotonicFrameClock {
        override suspend fun <R> withFrameNanos(onFrame: (Long) -> R): R {
            delay(16)
            return onFrame(test.testScheduler.currentTime * 1_000_000)
        }
    }

    @Test fun `a second swipe while the other part still settles doesn't leave it halfway`() = runTest {
        val scope = CoroutineScope(coroutineContext + Frames(this))
        val info = FoldState(scope, true) {}.also { it.range = 100f }
        val bars = FoldState(scope, true) {}.also { it.range = 50f }
        val drag = FoldDrag(info, bars, notch = 20f)
        drag.start()
        drag.dragBy(-130f)
        drag.settle(-3000f, fling)
        delay(20)
        assertTrue("still settling", bars.fraction > 0f && bars.fraction < 1f)
        // Back down before that is over, by the info only.
        drag.start()
        delay(40)
        drag.dragBy(20f)
        drag.settle(3000f, fling)
        delay(3_000)
        assertEquals(1f, info.fraction, 0f)
        assertEquals("on to where it was going", 0f, bars.fraction, 0f)
    }

    @Test fun `how a part is when a channel opens`() {
        val left = PanelFolds.Stored(folded = setOf(FoldPart.Bars))
        assertTrue(left.opensShown(FoldPart.Info))
        assertFalse(left.opensShown(FoldPart.Bars))
        val set = left.copy(info = FoldStart.Folded, bars = FoldStart.Shown)
        assertFalse(set.opensShown(FoldPart.Info))
        assertFalse(set.opensShown(FoldPart.LandscapeStats))
        assertTrue(set.opensShown(FoldPart.Bars))
    }
}
