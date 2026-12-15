package app.ultraviolet.ui.player

import app.ultraviolet.settings.Gesture
import app.ultraviolet.settings.GestureAction
import app.ultraviolet.settings.PlayerUiPrefs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TapCountingTest {
    @Test fun `a single tap waits only when a double or triple tap has an action`() {
        assertFalse(TapCounting.shouldWait(1, setOf(1)))
        assertTrue(TapCounting.shouldWait(1, setOf(1, 2)))
        assertTrue(TapCounting.shouldWait(1, setOf(1, 3)))
    }

    @Test fun `a double tap fires at once unless a triple tap has an action`() {
        assertFalse(TapCounting.shouldWait(2, setOf(1, 2)))
        assertTrue(TapCounting.shouldWait(2, setOf(1, 2, 3)))
        assertFalse(TapCounting.shouldWait(3, setOf(1, 2, 3)))
    }

    @Test fun `a sequence without an action of its own counts as one tap`() {
        assertEquals(2, TapCounting.resolve(2, setOf(1, 2, 3)))
        assertEquals(1, TapCounting.resolve(2, setOf(1, 3)))
        assertNull(TapCounting.resolve(2, setOf(3)))
        assertEquals(3, TapCounting.resolve(3, setOf(3)))
    }

    @Test fun `the defaults are controls, chat, clip`() {
        val prefs = PlayerUiPrefs()
        assertEquals(setOf(1, 2, 3), TapCounting.actionable(prefs))
        assertEquals(GestureAction.ToggleControls, prefs.singleTap)
        assertEquals(GestureAction.ToggleChat, prefs.doubleTap)
        assertEquals(GestureAction.Clip, prefs.tripleTap)
        assertEquals(GestureAction.None, prefs.longPress)
        assertEquals(setOf(1), TapCounting.actionable(prefs.copy(doubleTap = GestureAction.None, tripleTap = GestureAction.None)))
        assertEquals(Gesture.TripleTap, TapCounting.gestureFor(3))
    }
}

class VideoGeometryTest {
    @Test fun `a 16 by 9 video in a wider frame gets bars left and right`() {
        val b = VideoGeometry.fit(0f, 0f, 2400f, 1080f, 1920f, 1080f)
        assertEquals(240f, b.left, 0.01f)
        assertEquals(2160f, b.right, 0.01f)
        assertEquals(0f, b.top, 0.01f)
        assertEquals(1080f, b.bottom, 0.01f)
    }

    @Test fun `a 4 by 3 video in a 16 by 9 frame, and a frame that is offset`() {
        val b = VideoGeometry.fit(100f, 50f, 1600f, 900f, 1440f, 1080f)
        assertEquals(1200f, b.right - b.left, 0.01f)
        assertEquals(100f + 200f, b.left, 0.01f)
        assertEquals(50f, b.top, 0.01f)
    }

    @Test fun `a portrait video in a 16 by 9 frame gets bars at the sides, nothing known fills the frame`() {
        val b = VideoGeometry.fit(0f, 0f, 1600f, 900f, 1080f, 1920f)
        assertEquals(900f * 1080f / 1920f, b.right - b.left, 0.01f)
        val unknown = VideoGeometry.fit(0f, 0f, 1600f, 900f, 0f, 0f)
        assertEquals(VideoGeometry.Bounds(0f, 0f, 1600f, 900f), unknown)
    }
}
