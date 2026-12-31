package app.ultraviolet.playback

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UnseenPictureTest {
    @Test fun `rests once nothing has shown the picture for a while`() {
        val p = UnseenPicture(15_000)
        p.onOutput(shown = true)
        assertFalse(p.look(100_000))
        p.onOutput(shown = false)
        assertFalse(p.look(200_000)) // the clock starts here
        assertFalse(p.look(214_999))
        assertTrue(p.look(215_000))
        assertTrue(p.resting)
        assertFalse(p.look(215_010)) // told once
    }

    @Test fun `the short gap between two surfaces keeps the decoder`() {
        val p = UnseenPicture(15_000)
        p.onOutput(shown = false)
        p.look(0)
        p.look(14_000)
        p.onOutput(shown = true)
        p.onOutput(shown = false)
        assertFalse(p.look(16_000))
        assertFalse(p.resting)
    }

    @Test fun `back as soon as something shows it`() {
        val p = UnseenPicture(15_000)
        p.look(0)
        p.look(20_000)
        assertTrue(p.resting)
        p.onOutput(shown = true)
        assertFalse(p.resting)
    }

    @Test fun `a player that never shows its picture rests from the start`() {
        val p = UnseenPicture(0)
        assertTrue(p.resting)
        p.onOutput(shown = false)
        assertTrue(p.resting)
        assertFalse(p.look(0))
    }
}
