package app.ultraviolet.streaks

import app.ultraviolet.twitch.helix.Video
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class StreakStatusTest {
    private val hour = 3_600_000L
    private val start = 100 * hour
    private val session = StreakSession(start, start + 3 * hour, listOf("s1"))

    private fun of(
        live: Boolean,
        watched: Watched? = null,
        kept: Long? = null,
        count: CountState? = null,
        known: Int? = 5,
        marked: Boolean = false,
        saved: String? = null,
        s: StreakSession? = session,
        now: Long = start + 4 * hour,
        noStreak: Boolean = false,
        after: AfterStream? = null,
    ): StreakStatus? {
        val stored = if (noStreak) 0 else known
        // A count without [count]'s history: as if read long before the stream.
        val state = if (stored == null) count else (count ?: CountState(0, 0)).copy(count = stored)
        return StreakStatus.of(live, s, watched, kept, state, marked, saved, now, after)
    }

    @Test fun `offline - Twitch's answer after the stream decides over the app's record`() {
        val deadline = session.lastSeenMillis + StreakStatus.RECOVERY_MS
        val read = session.lastSeenMillis + WatchStreaks.NEW_STREAK_GAP_MS
        // Intact: watched elsewhere, nothing to save.
        assertEquals(StreakStatus.Kept(6), of(live = false, after = AfterStream("s1", read, 6, null)))
        assertEquals(StreakStatus.Kept(6), of(live = false, saved = "s1", after = AfterStream("s1", read, 6, null)))
        // Lost: nothing left to save.
        assertNull(of(live = false, after = AfterStream("s1", read, 0, 0)))
        assertNull(of(live = false, watched = Watched("s1", start + hour), after = AfterStream("s1", read, 0, 0)))
        // Suspended: missed with Twitch's count, also when it was watched here (that watch didn't count).
        assertEquals(StreakStatus.Missed(9, "s1", deadline), of(live = false, after = AfterStream("s1", read, 0, 9)))
        assertEquals(StreakStatus.Missed(9, "s1", deadline), of(live = false, watched = Watched("s1", start + hour), after = AfterStream("s1", read, 0, 9)))
        assertEquals(StreakStatus.Saving(9, deadline), of(live = false, saved = "s1", after = AfterStream("s1", read, 0, 9)))
        assertNull(of(live = false, after = AfterStream("s1", read, 0, 2))) // too short for Twitch to save
        // A plain "no streak" read leaves out suspended ones: it doesn't take that answer back.
        val none = CountState(read, read, prevCount = 9)
        assertEquals(StreakStatus.Missed(9, "s1", deadline), of(live = false, marked = true, count = none, noStreak = true, after = AfterStream("s1", read, 0, 9)))
        assertNull(of(live = false, marked = true, count = none, noStreak = true))
        // Not Twitch's word on this session: read too soon after it, another session's, or no answer with suspended ones.
        assertEquals(StreakStatus.Missed(5, "s1", deadline), of(live = false, after = AfterStream("s1", read - 1, 6, null)))
        assertEquals(StreakStatus.Missed(5, "s1", deadline), of(live = false, after = AfterStream("s0", read, 0, 0)))
        assertEquals(StreakStatus.Missed(5, "s1", deadline), of(live = false, after = AfterStream("s1", read, 0, null)))
        // Live, the app's own rules still apply.
        assertEquals(StreakStatus.AtRisk(5), of(live = true, after = AfterStream("s1", read, 0, 0)))
    }

    @Test fun `Twitch's answer after a stream is kept and read back`() {
        listOf(AfterStream("s1", 5L, 3, null), AfterStream("s1", 5L, 0, 4), AfterStream("s1", 5L, 0, 0)).forEach {
            assertEquals(it, AfterStream.decode(it.encode()))
        }
        assertEquals(AfterStream.Outcome.Intact, AfterStream("s", 0, 3, null).outcome)
        assertEquals(AfterStream.Outcome.Suspended, AfterStream("s", 0, 0, 4).outcome)
        assertEquals(AfterStream.Outcome.Lost, AfterStream("s", 0, 0, 0).outcome)
        assertNull(AfterStream("s", 0, 0, null).outcome)
        assertNull(AfterStream.decode("junk"))
    }

    @Test fun `nothing without a known streak or a reminder`() {
        assertNull(of(live = true, known = null))
        assertEquals(StreakStatus.AtRisk(null), of(live = true, known = null, marked = true))
    }

    @Test fun `live - at risk, not confirmed after a watch here, kept once Twitch says so`() {
        assertEquals(StreakStatus.AtRisk(5), of(live = true))
        assertEquals(StreakStatus.Unconfirmed(5), of(live = true, watched = Watched("s1", start + hour)))
        assertEquals(StreakStatus.Kept(5), of(live = true, kept = start + hour))
        // An older bonus is the previous stream's.
        assertEquals(StreakStatus.AtRisk(5), of(live = true, kept = start - hour))
        // The count changed during the stream from a value read during it: Twitch counted it.
        assertEquals(StreakStatus.Kept(5), of(live = true, count = CountState(start + 2 * hour, start + 2 * hour, start + hour)))
        // Changed, but the lower count was read before the stream: maybe the previous one's rise, read late.
        assertEquals(StreakStatus.Unconfirmed(5), of(live = true, count = CountState(start + 2 * hour, start + 2 * hour, start - hour)))
        // The first count ever read, during the stream: no proof of anything.
        assertEquals(StreakStatus.AtRisk(5), of(live = true, count = CountState(start + hour, start + hour, null)))
    }

    @Test fun `offline - a missed stream can be saved for a day, from a streak of three`() {
        val deadline = session.lastSeenMillis + StreakStatus.RECOVERY_MS
        assertEquals(StreakStatus.Missed(5, "s1", deadline), of(live = false))
        assertEquals(StreakStatus.Missed(null, "s1", deadline), of(live = false, known = null, marked = true))
        assertNull(of(live = false, known = 2)) // too short for Twitch to save
        assertNull(of(live = false, now = deadline + 1))
        assertEquals(StreakStatus.Saving(5, deadline), of(live = false, saved = "s1"))
        assertEquals(StreakStatus.Missed(5, "s1", deadline), of(live = false, saved = "old"))
        assertEquals(StreakStatus.Kept(5), of(live = false, kept = start + hour))
        assertEquals(StreakStatus.Unconfirmed(5), of(live = false, watched = Watched("s1", start + hour)))
        assertNull(of(live = false, s = null))
    }

    @Test fun `a count that fell is no proof the stream counted`() {
        val fell = CountState(start + 2 * hour, start + 2 * hour, start + hour, prevCount = 6)
        assertEquals(StreakStatus.AtRisk(5), of(live = true, count = fell))
        assertEquals(StreakStatus.Missed(5, "s1", session.lastSeenMillis + StreakStatus.RECOVERY_MS), of(live = false, count = fell))
        assertEquals(StreakStatus.AtRisk(null), of(live = true, known = null, marked = true, count = fell))
        // Rose from a value read during the stream: counted.
        assertEquals(StreakStatus.Kept(5), of(live = true, count = CountState(start + 2 * hour, start + 2 * hour, start + hour, prevCount = 4)))
    }

    @Test fun `offline - a rise read across the stream's start still leaves it missed`() {
        val deadline = session.lastSeenMillis + StreakStatus.RECOVERY_MS
        assertEquals(StreakStatus.Missed(5, "s1", deadline), of(live = false, count = CountState(start + 2 * hour, start + 2 * hour, start - hour)))
    }

    @Test fun `offline - Twitch said no streak during the stream - nothing to save`() {
        assertNull(of(live = false, known = null, marked = true, count = CountState(start + hour, start + hour), noStreak = true))
        // A 0 read before this stream says nothing about it.
        val deadline = session.lastSeenMillis + StreakStatus.RECOVERY_MS
        assertEquals(StreakStatus.Missed(null, "s1", deadline), of(live = false, known = null, marked = true, count = CountState(start - hour, start - hour), noStreak = true))
    }

    @Test fun `offline only a little while - not missed yet, it may be restarting`() {
        val soon = session.lastSeenMillis + WatchStreaks.NEW_STREAK_GAP_MS - 1
        assertNull(of(live = false, now = soon))
        assertEquals(StreakStatus.Unconfirmed(5), of(live = false, now = soon, watched = Watched("s1", start + hour)))
        val deadline = session.lastSeenMillis + StreakStatus.RECOVERY_MS
        assertEquals(StreakStatus.Missed(5, "s1", deadline), of(live = false, now = session.lastSeenMillis + WatchStreaks.NEW_STREAK_GAP_MS))
    }

    @Test fun `start unknown - a bonus during the stream still counts`() {
        val noStart = StreakSession(0, start + 3 * hour, listOf("s1"))
        assertEquals(StreakStatus.Kept(5), of(live = true, s = noStart, kept = start + hour))
    }

    @Test fun `the missed stream's past broadcast - by stream ID, else the newest since it began`() {
        val old = Video("v0", createdAt = "1970-01-05T00:00:00Z")
        val byTime = Video("v1", createdAt = java.time.Instant.ofEpochMilli(start + 60_000).toString())
        val byId = Video("v2", createdAt = "1970-01-01T00:00:00Z", streamId = "s1")
        assertEquals("v2", StreakStatus.pickVod(listOf(byTime, byId, old), listOf("s1"), start)?.id)
        assertEquals("v1", StreakStatus.pickVod(listOf(byTime, old), listOf("s1"), start)?.id)
        assertNull(StreakStatus.pickVod(listOf(old), listOf("s1"), start))
        assertNull(StreakStatus.pickVod(listOf(byTime), listOf("s1"), 0))
        // Another stream's past broadcast, made after this one began: not this one's.
        val other = Video("v3", createdAt = java.time.Instant.ofEpochMilli(start + 5 * hour).toString(), streamId = "s2")
        assertEquals("v1", StreakStatus.pickVod(listOf(other, byTime), listOf("s1"), start)?.id)
        assertNull(StreakStatus.pickVod(listOf(other), listOf("s1"), start))
    }
}
