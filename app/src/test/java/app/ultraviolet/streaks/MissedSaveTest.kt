package app.ultraviolet.streaks

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MissedSaveTest {
    private fun marks(missed: String?, saveFailed: String?) = WatchStreaks.missedMarks("s1", missed, saveFailed)

    @Test fun `a save that fails before the worker marks it handled is still told`() {
        // StreakSaveService writes its failure, then StreakWorker's "save started" lands: the failure stands.
        assertEquals(Pair(false, true), marks(missed = "s1", saveFailed = "s1"))
    }

    @Test fun `handled, told or still to do`() {
        assertEquals(Pair(true, false), marks(missed = "s1", saveFailed = null))
        assertEquals(Pair(false, false), marks(missed = null, saveFailed = null))
        // Another stream's marks say nothing about this one.
        assertEquals(Pair(false, false), marks(missed = "s0", saveFailed = "s0"))
    }

    @Test fun `the previous build's failure mark still counts`() {
        assertEquals(Pair(false, true), marks(missed = "save_failed:s1", saveFailed = null))
    }

    @Test fun `background players share Twitch's two lanes`() {
        val lanes = Lanes<BackgroundPlayer.Owner>()
        assertTrue(lanes.claim("lurk:a", BackgroundPlayer.Owner.Lurk, 2))
        assertFalse(lanes.claim("lurk:a", BackgroundPlayer.Owner.Lurk, 2)) // one lane per key
        assertTrue(lanes.claim(BackgroundPlayer.SAVE_KEY, BackgroundPlayer.Owner.StreakSave, 2))
        assertFalse(lanes.claim("lurk:b", BackgroundPlayer.Owner.Lurk, 2)) // both taken
        lanes.release("lurk:a")
        // The user's own stream takes one: a capacity of 1 with one held leaves none.
        assertFalse(lanes.claim("lurk:b", BackgroundPlayer.Owner.Lurk, 1))
        assertTrue(lanes.claim("lurk:b", BackgroundPlayer.Owner.Lurk, 2))
        assertEquals(listOf(BackgroundPlayer.Owner.StreakSave, BackgroundPlayer.Owner.Lurk), lanes.holders())
        lanes.release("other") // not held: no effect
        assertEquals(2, lanes.size)
        assertTrue(BackgroundPlayer.SAVE_KEY in lanes)
        // A raid followed: the lane goes on under the raided channel, never free in between.
        assertFalse(lanes.handOver("lurk:b", BackgroundPlayer.SAVE_KEY))
        assertFalse(lanes.handOver("lurk:a", "lurk:c")) // not held
        assertTrue(lanes.handOver("lurk:b", "lurk:c"))
        assertTrue("lurk:c" in lanes && "lurk:b" !in lanes && lanes.size == 2)
    }
}
