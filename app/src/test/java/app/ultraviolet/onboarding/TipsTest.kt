package app.ultraviolet.onboarding

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TipsTest {
    @Test fun `a fresh install shows the intro, an updated app doesn't`() {
        assertTrue(Tips.showIntro(null, firstInstallMs = 1_000, lastUpdateMs = 1_000))
        assertFalse(Tips.showIntro(null, firstInstallMs = 1_000, lastUpdateMs = 5_000))
    }

    @Test fun `what was saved wins`() {
        assertFalse(Tips.showIntro(true, 1_000, 1_000))
        assertTrue(Tips.showIntro(false, 1_000, 5_000))
    }

    @Test fun `tips come round in order and wrap`() {
        assertEquals(listOf(0, 1, 2, 0, 1), (0..4).map { Tips.index(it, 3) })
        assertEquals(1, Tips.next(0))
        assertEquals(0, Tips.next(Int.MAX_VALUE))
        assertEquals(0, Tips.index(5, 0))
        assertEquals(2, Tips.index(-1, 3))
    }
}
