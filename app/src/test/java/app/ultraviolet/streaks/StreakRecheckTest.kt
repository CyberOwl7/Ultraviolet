package app.ultraviolet.streaks

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StreakRecheckTest {
    private val start = 1_000_000_000L
    private val watchedAt = start + 10 * 60_000L
    private val now = watchedAt + WatchStreaks.RECHECK_AFTER_MS + 60_000L
    private val watched = Watched("s1", watchedAt)

    /** The count unchanged since before the stream, read just now. */
    private val sameCount = CountState(sinceMillis = start - 86_400_000L, readAtMillis = now)

    private fun decide(
        watched: Watched? = null,
        notified: String? = null,
        rechecked: String? = null,
        keptAt: Long? = null,
        count: CountState? = null,
        at: Long = now,
        session: StreakSession = StreakSession(start, at, listOf("s1")),
    ) = WatchStreaks.reminderFor(session, watched, notified, rechecked, keptAt, count, at)

    @Test
    fun unwatchedStreamIsRemindedOnce() {
        assertEquals(StreakReminder.Remind, decide())
        assertEquals(StreakReminder.None, decide(notified = "s1"))
        assertEquals(StreakReminder.Remind, decide(watched = Watched("s0", start - 1), notified = "s0"))
    }

    @Test
    fun watchedButCountUnmovedIsRecheckedOnce() {
        assertEquals(StreakReminder.Recheck, decide(watched = watched, count = sameCount))
        assertEquals(StreakReminder.None, decide(watched = watched, count = sameCount, rechecked = "s1"))
        // A milestone bonus from an earlier stream doesn't confirm this one.
        assertEquals(StreakReminder.Recheck, decide(watched = watched, count = sameCount, keptAt = start - 60_000L))
    }

    @Test
    fun noBonusIsNoProofOfAMiss() {
        // Twitch pays the bonus only at milestones: without one, the count decides.
        assertEquals(StreakReminder.None, decide(watched = watched, count = CountState(start + 20 * 60_000L, now)))
    }

    @Test
    fun countChangeOrBonusDuringThisStreamConfirmsIt() {
        assertEquals(StreakReminder.None, decide(watched = watched, count = CountState(watchedAt + 1, now)))
        assertEquals(StreakReminder.None, decide(watched = watched, count = sameCount, keptAt = start + 700_000L))
        assertEquals(StreakReminder.None, decide(keptAt = start + 60_000L)) // kept before it counted as watched here
    }

    @Test
    fun aRiseReadLateFromTheLastStreamIsNoProof() {
        // Yesterday's rise first read during this stream: the lower count was last seen before it started.
        val lateRise = CountState(sinceMillis = start + 2 * 60_000L, readAtMillis = now, prevReadAtMillis = start - 86_400_000L)
        assertEquals(StreakReminder.Recheck, decide(watched = watched, count = lateRise))
        // The lower count seen during this stream, then the rise: Twitch counted it.
        assertEquals(StreakReminder.None, decide(watched = watched, count = lateRise.copy(prevReadAtMillis = start + 60_000L)))
    }

    @Test
    fun aWatchWithoutItsTimeIsNotRechecked() {
        // Kept by an older build ("streamId" only): its grace can't be told.
        assertFalse(WatchStreaks.recheckDue(StreakSession(start, now, listOf("s1")), Watched("s1", 0L), null, now))
        assertEquals(StreakReminder.None, decide(watched = Watched("s1", 0L), count = sameCount))
    }

    @Test
    fun withoutAFreshReadTheWatchIsTrusted() {
        assertEquals(StreakReminder.None, decide(watched = watched, count = null)) // no web login, or no streak
        assertEquals(StreakReminder.None, decide(watched = watched, count = sameCount.copy(readAtMillis = watchedAt + 60_000L)))
    }

    @Test
    fun twitchGetsTimeToRaiseTheCount() {
        val early = watchedAt + WatchStreaks.RECHECK_AFTER_MS - 1
        assertFalse(WatchStreaks.recheckDue(StreakSession(start, now, listOf("s1")), watched, null, early))
        assertEquals(StreakReminder.None, decide(watched = watched, count = sameCount.copy(readAtMillis = early), at = early))
        assertTrue(WatchStreaks.recheckDue(StreakSession(start, now, listOf("s1")), watched, null, now))
        assertFalse(WatchStreaks.recheckDue(StreakSession(start, now, listOf("s1")), watched, "s1", now))
    }

    @Test
    fun restartWithinThirtyMinutesIsTheSameStream() {
        val first = StreakSession.next(null, "s1", start, start + 60_000L)
        val seenLast = start + 2 * 60 * 60_000L
        val restart = StreakSession.next(first.copy(lastSeenMillis = seenLast), "s2", seenLast + 20 * 60_000L, seenLast + 25 * 60_000L)
        assertEquals(StreakSession(start, seenLast + 25 * 60_000L, listOf("s1", "s2")), restart)
        // Watched or reminded in the first part: the restart needs no reminder of its own.
        assertEquals(StreakReminder.None, decide(watched = Watched("s1", watchedAt), session = restart, count = CountState(start + 1, now)))
        assertEquals(StreakReminder.None, decide(notified = "s1", session = restart))
        // The count moved during the first part: no false re-check in the restart.
        assertEquals(StreakReminder.None, decide(watched = watched, session = restart, count = CountState(start + 60_000L, now)))
    }

    @Test
    fun streamAfterTheGapIsNew() {
        val first = StreakSession(start, start + 60_000L, listOf("s1"))
        val later = start + 60_000L + WatchStreaks.NEW_STREAK_GAP_MS
        assertEquals(StreakSession(later, later, listOf("s2")), StreakSession.next(first, "s2", later, later))
        // Unknown start: can't tell it came within the gap, so new.
        assertEquals(listOf("s2"), StreakSession.next(first, "s2", 0L, start + 120_000L).streamIds)
        assertEquals(first.copy(lastSeenMillis = later), StreakSession.next(first, "s1", start, later))
    }

    @Test
    fun sessionRoundTrips() {
        val s = StreakSession(5L, 9L, listOf("a", "b"))
        assertEquals(s, StreakSession.decode(s.encode()))
        assertEquals(null, StreakSession.decode("junk"))
    }

    @Test
    fun watchedParsesOldAndNewValues() {
        assertEquals(Watched("123", 0L), Watched.parse("123"))
        assertEquals(Watched("123", 456L), Watched.parse("123:456"))
    }
}
