package app.ultraviolet.streaks

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UnseenStreamTest {
    private val hour = 3_600_000L
    private val now = 70 * hour
    private val seen = StreakSession(10 * hour, 50 * hour, listOf("s1"))

    @Test fun `Twitch's video length`() {
        assertEquals((3 * 3600 + 8 * 60 + 33) * 1000L, StreakSession.parseDuration("3h8m33s"))
        assertEquals(45 * 60_000L, StreakSession.parseDuration("45m"))
        assertEquals(17_000L, StreakSession.parseDuration("17s"))
        assertEquals(0L, StreakSession.parseDuration("soon"))
    }

    @Test fun `a stream between two checks becomes the latest session`() {
        assertEquals(StreakSession(60 * hour, 61 * hour, listOf("s2")), StreakSession.fromVod(seen, "s2", 60 * hour, hour, now))
        // Never seen live before.
        assertEquals(StreakSession(65 * hour, 66 * hour, listOf("s3")), StreakSession.fromVod(null, "s3", 65 * hour, hour, now))
    }

    @Test fun `a restart within the gap is the same stream for the streak`() {
        val start = 50 * hour + 10 * 60_000L
        assertEquals(StreakSession(10 * hour, start + hour, listOf("s1", "s2")), StreakSession.fromVod(seen, "s2", start, hour, now))
    }

    @Test fun `only a stream the check hasn't seen and may still save is worth reading about`() {
        assertTrue(StreakSession.unseen(seen, "s2", 60 * hour, now))
        assertTrue(StreakSession.unseen(null, "s2", 60 * hour, now))
        assertFalse(StreakSession.unseen(seen, "s1", 60 * hour, now))
        assertFalse(StreakSession.unseen(seen, "s0", 40 * hour, now))
        assertFalse(StreakSession.unseen(null, "s2", 60 * hour, 60 * hour + 48 * hour + StreakStatus.RECOVERY_MS + 1))
    }

    @Test fun `nothing new - known, older than the last sighting, past saving, or no stream`() {
        assertNull(StreakSession.fromVod(seen, "s1", 60 * hour, hour, now))
        assertNull(StreakSession.fromVod(seen, "s0", 40 * hour, hour, now))
        assertNull(StreakSession.fromVod(null, "s4", 70 * hour, hour, 70 * hour + hour + StreakStatus.RECOVERY_MS + 1))
        assertNull(StreakSession.fromVod(seen, null, 60 * hour, hour, now))
    }
}
