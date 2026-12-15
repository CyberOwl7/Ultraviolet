package app.ultraviolet.streaks

import app.ultraviolet.session.Account
import app.ultraviolet.twitch.chat.NoticeCategory
import app.ultraviolet.twitch.live.LiveEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StreakEarnedTest {
    private val bonus = LiveEvent.PointsEarned("u", "42", 450, "WATCH_STREAK", balance = 1_450)

    @Test
    fun onlyTheWatchStreakReasonCounts() {
        assertTrue(StreakEarned.isStreakBonus(bonus))
        assertFalse(StreakEarned.isStreakBonus(bonus.copy(reason = "WATCH")))
        assertFalse(StreakEarned.isStreakBonus(bonus.copy(reason = "CLAIM")))
    }

    @Test
    fun chatCardIsTheUsersOwnStreakWithoutACount() {
        val me = Account("u", "me", "Me", "")
        val n = StreakEarned.notice(bonus, me, 1_000L, "kept")
        assertEquals(NoticeCategory.WATCH_STREAK, n.info.category)
        assertEquals("42", n.info.channelId)
        assertEquals("u", n.info.userId)
        assertEquals("450", n.info.params["reward"])
        // No milestone: shown with its own text and never remembered as a shared streak length.
        assertNull(n.info.params["milestone"])
        assertEquals("kept", n.text)
    }

    @Test
    fun sharedCountAndKeptTimeMerge() {
        assertNull(KnownStreak.merge(null, null))
        assertEquals(KnownStreak(null, 0L, 5L), KnownStreak.merge(null, 5L))
        assertEquals(KnownStreak(4, 2L, 5L), KnownStreak.merge(KnownStreak(4, 2L), 5L))
        assertEquals(KnownStreak(4, 2L, null), KnownStreak.merge(KnownStreak(4, 2L), null))
    }

    @Test
    fun keptCountsForTwelveHours() {
        val now = 100 * 60 * 60_000L
        assertTrue(KnownStreak(null, 0, now - 60_000).keptRecently(now))
        assertFalse(KnownStreak(3, 0, now - KnownStreak.KEPT_FOR_MS).keptRecently(now))
        assertFalse(KnownStreak(3, 0, null).keptRecently(now))
    }
}
