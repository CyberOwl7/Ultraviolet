package app.ultraviolet.streaks

import app.ultraviolet.twitch.helix.Clip
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LurkPlanTest {
    private fun c(id: String, start: Long, need: Boolean, streak: Boolean = false, lurk: Boolean = false, lurked: Long = 0) =
        LurkCandidate(id, "s-$id", start, need, streak, lurk, lurked)

    private fun LurkPlan.pick(candidates: List<LurkCandidate>, stopped: Set<String> = emptySet()) = order(candidates, stopped).firstOrNull()

    @Test fun `streaks first - the watch streak list first, then the longest running`() {
        val pick = LurkPlan.pick(listOf(c("new", 300, true, streak = true), c("old", 100, true, streak = true), c("lurkOnly", 50, true, lurk = true)))
        assertEquals("old", pick?.candidate?.channelId)
        assertEquals(LurkPurpose.Streak, pick?.purpose)
        // Only the auto-lurk list still to keep: its streak is kept too.
        assertEquals(LurkPick(c("lurkOnly", 50, true, lurk = true), LurkPurpose.Streak), LurkPlan.pick(listOf(c("lurkOnly", 50, true, lurk = true), c("b", 10, false, lurk = true))))
        // An unknown start goes last.
        assertEquals("known", LurkPlan.pick(listOf(c("unknown", 0, true, streak = true), c("known", 900, true, streak = true)))?.candidate?.channelId)
    }

    @Test fun `a raid gone along with`() {
        assertEquals(LurkPurpose.Raid, LurkPlan.afterRaid(LurkPurpose.Streak))
        assertEquals(LurkPurpose.Raid, LurkPlan.afterRaid(LurkPurpose.Raid))
        assertEquals(LurkPurpose.User, LurkPlan.afterRaid(LurkPurpose.User))
        assertNull(LurkPlan.afterRaid(LurkPurpose.Drops))
        assertTrue(LurkPlan.replaces(LurkPick(c("a", 1, true, streak = true), LurkPurpose.Streak), "r", LurkPurpose.Raid))
        assertFalse(LurkPlan.replaces(LurkPick(c("a", 1, false, lurk = true), LurkPurpose.Balance), "r", LurkPurpose.Raid))
        // The user's own lurk may take its place.
        val slot = LurkPlan.slotForUser("x", listOf(RunningLurk("s", LurkPurpose.Streak), RunningLurk("r", LurkPurpose.Raid)), 0)
        assertEquals(LurkSlot.Replace(listOf("r")), slot)
    }

    @Test fun `then the auto-lurk list by turns, never a channel only on the streak list`() {
        val pick = LurkPlan.pick(listOf(c("streakOnly", 1, false, streak = true), c("a", 100, false, lurk = true, lurked = 40), c("b", 200, false, lurk = true, lurked = 10)))
        assertEquals(LurkPick(c("b", 200, false, lurk = true, lurked = 10), LurkPurpose.Balance), pick)
        assertNull(LurkPlan.pick(listOf(c("streakOnly", 1, false, streak = true))))
        // Even turns: the longest running first.
        assertEquals("a", LurkPlan.pick(listOf(c("b", 200, false, lurk = true), c("a", 100, false, lurk = true)))?.candidate?.channelId)
    }

    /** Plays turns of 20 minutes in [lanes] lanes for [turns] rounds; how many each channel got. */
    private fun share(percents: Map<String, Int>, lanes: Int, turns: Int): Map<String, Int> {
        val got = percents.mapValues { 0 }.toMutableMap()
        repeat(turns) {
            val live = percents.map { (id, percent) -> c(id, 100, false, lurk = true, lurked = got.getValue(id) * 20 * 60_000L).copy(percent = percent) }
            LurkPlan.order(live).take(lanes).forEach { got[it.candidate.channelId] = got.getValue(it.candidate.channelId) + 1 }
        }
        return got
    }

    @Test fun `the lurk priority shares out the turns`() {
        assertEquals(mapOf("a" to 40, "b" to 20, "c" to 0), share(mapOf("a" to 100, "b" to 50, "c" to 0), lanes = 1, turns = 60))
        assertEquals(mapOf("a" to 60, "b" to 30, "c" to 30), share(mapOf("a" to 100, "b" to 50, "c" to 50), lanes = 2, turns = 60))
        // The same percentage, whichever it is: even turns.
        assertEquals(mapOf("a" to 20, "b" to 20, "c" to 20), share(mapOf("a" to 10, "b" to 10, "c" to 10), lanes = 1, turns = 60))
        // Nothing lurked yet: the highest first.
        assertEquals("b", LurkPlan.pick(listOf(c("a", 100, false, lurk = true), c("b", 200, false, lurk = true).copy(percent = 60)))?.candidate?.channelId)
    }

    @Test fun `streaks come first whatever the priority, also at 0 percent`() {
        val order = LurkPlan.order(listOf(c("full", 50, false, lurk = true).copy(percent = 100), c("none", 100, true, lurk = true).copy(percent = 0)))
        assertEquals(listOf("none" to LurkPurpose.Streak, "full" to LurkPurpose.Balance), order.map { it.candidate.channelId to it.purpose })
        // Set to 0% while it plays: a lurk by turns ends, one for the streak goes on.
        assertFalse(LurkPlan.stillPicked(LurkPurpose.Balance, false, true, false, turns = LurkPlan.takesTurns(0, priority = false)))
        assertTrue(LurkPlan.stillPicked(LurkPurpose.Streak, false, true, false, turns = false))
        // Creator support's priority switch goes over the percentage, for picking and for playing on.
        val creator = c("cr", 50, false, lurk = true).copy(percent = 0, priority = true)
        assertEquals("cr", LurkPlan.pick(listOf(creator))?.candidate?.channelId)
        assertTrue(LurkPlan.takesTurns(0, priority = true))
    }

    @Test fun `every stream in turn, for when one can't be played`() {
        val order = LurkPlan.order(listOf(c("turn", 100, false, lurk = true), c("b", 300, true, streak = true), c("a", 200, true, streak = true)))
        assertEquals(listOf("a" to LurkPurpose.Streak, "b" to LurkPurpose.Streak, "turn" to LurkPurpose.Balance), order.map { it.candidate.channelId to it.purpose })
    }

    @Test fun `streams the user stopped are left alone`() {
        assertEquals("b", LurkPlan.pick(listOf(c("a", 100, true, streak = true), c("b", 200, true, streak = true)), setOf("s-a"))?.candidate?.channelId)
    }

    @Test fun `a lurk ends when its channel leaves the list it was picked from`() {
        fun picked(purpose: LurkPurpose, streak: Boolean = false, lurk: Boolean = false, creator: Boolean = false) =
            LurkPlan.stillPicked(purpose, streak, lurk, creator)
        assertTrue(picked(LurkPurpose.Balance, lurk = true))
        assertFalse(picked(LurkPurpose.Balance, streak = true)) // the streak list has no turns
        assertTrue(picked(LurkPurpose.Balance, creator = true))
        assertTrue(picked(LurkPurpose.Streak, streak = true))
        assertTrue(picked(LurkPurpose.Streak, lurk = true))
        assertFalse(picked(LurkPurpose.Streak))
        // Not from a list.
        assertTrue(picked(LurkPurpose.User))
        assertTrue(picked(LurkPurpose.Drops))
    }

    @Test fun `only a streak to keep cuts a turn short`() {
        val streak = LurkPick(c("a", 1, true, streak = true), LurkPurpose.Streak)
        val turn = LurkPick(c("a", 1, false, lurk = true), LurkPurpose.Balance)
        assertTrue(LurkPlan.replaces(streak, "other", LurkPurpose.Balance))
        assertFalse(LurkPlan.replaces(streak, "a", LurkPurpose.Balance))
        assertFalse(LurkPlan.replaces(streak, "other", LurkPurpose.Streak))
        assertFalse(LurkPlan.replaces(turn, "other", LurkPurpose.Balance))
    }

    @Test fun `a drops lurk cuts a turn short and gives way to a streak only`() {
        val streak = LurkPick(c("a", 1, true, streak = true), LurkPurpose.Streak)
        val drops = LurkPick(c("a", 1, false), LurkPurpose.Drops)
        val turn = LurkPick(c("a", 1, false, lurk = true), LurkPurpose.Balance)
        assertTrue(LurkPlan.replaces(drops, "other", LurkPurpose.Balance))
        assertFalse(LurkPlan.replaces(drops, "other", LurkPurpose.Streak))
        assertTrue(LurkPlan.replaces(streak, "other", LurkPurpose.Drops))
        assertFalse(LurkPlan.replaces(turn, "other", LurkPurpose.Drops))
        assertFalse(LurkPlan.replaces(drops, "other", LurkPurpose.Drops))
    }

    @Test fun `two lanes - a free one first, else a turn makes way for a streak`() {
        val streak = LurkPick(c("a", 1, true, streak = true), LurkPurpose.Streak)
        val turn = LurkPick(c("a", 1, false, lurk = true), LurkPurpose.Balance)
        assertEquals(LurkSlot.Free, LurkPlan.slotFor(streak, emptyList(), LurkPlan.MAX_CONCURRENT))
        assertEquals(LurkSlot.Free, LurkPlan.slotFor(turn, listOf(RunningLurk("b", LurkPurpose.Streak)), 1))
        // Already lurked: not a second time.
        assertNull(LurkPlan.slotFor(streak, listOf(RunningLurk("a", LurkPurpose.Balance)), 1))
        val full = listOf(RunningLurk("b", LurkPurpose.Streak), RunningLurk("c", LurkPurpose.Balance))
        assertEquals(LurkSlot.Replace(listOf("c")), LurkPlan.slotFor(streak, full, 0))
        assertNull(LurkPlan.slotFor(turn, full, 0))
        assertNull(LurkPlan.slotFor(streak, listOf(RunningLurk("b", LurkPurpose.Streak), RunningLurk("d", LurkPurpose.Streak)), 0))
    }

    @Test fun `the user opened a stream over two lurks - both turns end for a streak, or nothing does`() {
        val streak = LurkPick(c("a", 1, true, streak = true), LurkPurpose.Streak)
        val turns = listOf(RunningLurk("b", LurkPurpose.Balance), RunningLurk("c", LurkPurpose.Drops))
        assertEquals(LurkSlot.Replace(listOf("b", "c")), LurkPlan.slotFor(streak, turns, -1))
        // Ending the one turn would leave the other streak's lurk in the only lane: neither is cut short.
        assertNull(LurkPlan.slotFor(streak, listOf(RunningLurk("b", LurkPurpose.Streak), RunningLurk("c", LurkPurpose.Balance)), -1))
        // Two streams of the user's own: no lane at all.
        assertNull(LurkPlan.slotFor(streak, turns, -2))
    }

    @Test fun `creator support with priority - first among the turns, after streaks to keep`() {
        val creator = LurkCandidate("cr", "s-cr", 50, false, false, true, lurkedMs = 999_999, priority = true)
        val order = LurkPlan.order(listOf(c("a", 100, false, lurk = true), creator, c("s", 10, true, streak = true)))
        assertEquals(listOf("s", "cr", "a"), order.map { it.candidate.channelId })
        // Without priority it waits its turn like the rest of the list.
        assertEquals("a", LurkPlan.pick(listOf(creator.copy(priority = false), c("a", 100, false, lurk = true)))?.candidate?.channelId)
    }

    @Test fun `creator support with priority cuts a plain turn short, not a streak or itself`() {
        val creator = LurkPick(LurkCandidate("cr", "s-cr", 50, false, false, true, priority = true), LurkPurpose.Balance)
        assertTrue(LurkPlan.replaces(creator, "a", LurkPurpose.Balance))
        assertFalse(LurkPlan.replaces(creator, "a", LurkPurpose.Streak))
        assertFalse(LurkPlan.replaces(creator, "cr", LurkPurpose.Balance))
        assertFalse(LurkPlan.replaces(creator, "b", LurkPurpose.Balance, activePriority = true))
        val full = listOf(RunningLurk("b", LurkPurpose.Streak), RunningLurk("c", LurkPurpose.Balance))
        assertEquals(LurkSlot.Replace(listOf("c")), LurkPlan.slotFor(creator, full, 0))
    }
    @Test fun `a stream the user asked for takes a free lane, else that of a lurk the app started, by turns first`() {
        val streak = RunningLurk("s", LurkPurpose.Streak)
        val turn = RunningLurk("t", LurkPurpose.Balance)
        val mine = RunningLurk("m", LurkPurpose.User)
        assertEquals(LurkSlot.Free, LurkPlan.slotForUser("x", listOf(streak), 1))
        assertEquals(LurkSlot.Replace(listOf("t")), LurkPlan.slotForUser("x", listOf(streak, turn), 0))
        assertEquals(LurkSlot.Replace(listOf("s")), LurkPlan.slotForUser("x", listOf(streak, mine), 0))
        assertNull(LurkPlan.slotForUser("x", listOf(mine, RunningLurk("n", LurkPurpose.User)), 0))
        // The user's own streams in the app take the lanes, and nothing that could go is lurking.
        assertNull(LurkPlan.slotForUser("x", emptyList(), 0))
        // Lurked by the app already: that lurk makes way for the user's, nobody else's does.
        assertEquals(LurkSlot.Replace(listOf("s")), LurkPlan.slotForUser("s", listOf(streak, turn), 0))
    }

    @Test fun `no automatic lurk ends one the user started`() {
        val streak = LurkPick(c("a", 1, true, streak = true), LurkPurpose.Streak)
        assertFalse(LurkPlan.replaces(streak, "m", LurkPurpose.User))
        assertNull(LurkPlan.slotFor(streak, listOf(RunningLurk("m", LurkPurpose.User), RunningLurk("n", LurkPurpose.User)), 0))
    }
}

class SaveTargetTest {
    @Test fun `a past broadcast or clips, kept and read back`() {
        assertEquals(SaveTarget.Vod("123"), SaveTarget.decode(SaveTarget.Vod("123").encode()))
        val clips = SaveTarget.Clips(listOf("Fancy-Clip-a1", "Other-b2"))
        assertEquals(clips, SaveTarget.decode(clips.encode()))
        assertNull(SaveTarget.decode(""))
        assertNull(SaveTarget.decode("clips:"))
        assertEquals("https://www.twitch.tv/me/clip/Fancy-Clip-a1", clips.url("me"))
        assertEquals("https://www.twitch.tv/videos/123", SaveTarget.Vod("123").url("me"))
    }

    @Test fun `what a save has the user watch`() {
        assertTrue(SaveTarget.Vod("123").covers("123"))
        assertFalse(SaveTarget.Vod("123").covers("Clip-a"))
        assertTrue(SaveTarget.Clips(listOf("Clip-a", "Clip-b")).covers("Clip-b"))
        assertFalse(SaveTarget.Clips(listOf("Clip-a")).covers("123"))
    }

    @Test fun `only clips of the missed stream, oldest first`() {
        val start = java.time.Instant.parse("2026-12-08T20:00:00Z").toEpochMilli()
        val offline = java.time.Instant.parse("2026-12-08T23:10:00Z").toEpochMilli()
        val session = StreakSession(start, start + 3 * 3_600_000L, listOf("s1"))
        val window = StreakStatus.clipWindow(session, offline)!!
        val clips = listOf(
            Clip("before", createdAt = "2026-12-08T10:00:00Z"), // the stream before
            Clip("late", createdAt = "2026-12-08T22:00:00Z"),
            Clip("early", createdAt = "2026-12-08T20:30:00Z"),
            Clip("fromVod", createdAt = "2026-12-08T21:00:00Z", videoId = "999"), // another stream's past broadcast
            Clip("after", createdAt = "2026-12-08T23:30:00Z"), // after it was seen offline
            Clip("bad", createdAt = "?"),
        )
        assertEquals(listOf("early", "late"), StreakStatus.pickClips(clips, window))
        // A clock a little off at the start still counts.
        assertEquals(listOf("edge"), StreakStatus.pickClips(listOf(Clip("edge", createdAt = "2026-12-08T19:59:00Z")), window))
        // Seen offline only much later: a stream the app didn't see may have begun since, so its clips don't count.
        val later = StreakStatus.clipWindow(session, offline + 10 * 3_600_000L)!!
        assertEquals(listOf("late"), StreakStatus.pickClips(listOf(Clip("late", createdAt = "2026-12-08T22:00:00Z"), Clip("nextStream", createdAt = "2026-12-09T01:00:00Z")), later))
        // Its start unknown: no clip can be told to be this stream's.
        assertNull(StreakStatus.clipWindow(session.copy(startMillis = 0), offline))
    }

    @Test fun `clips after the last sighting come last, not never`() {
        val start = java.time.Instant.parse("2026-12-08T19:00:00Z").toEpochMilli()
        val lastSeen = java.time.Instant.parse("2026-12-08T20:15:00Z").toEpochMilli() // the worker held back by Doze
        val offline = java.time.Instant.parse("2026-12-08T23:10:00Z").toEpochMilli()
        val session = StreakSession(start, lastSeen, listOf("s1"))
        val window = StreakStatus.clipWindow(session, offline)!!
        val wide = StreakStatus.clipWindow(session, offline, capped = false)!!
        val clips = listOf(Clip("late", createdAt = "2026-12-08T22:00:00Z"), Clip("seen", createdAt = "2026-12-08T20:00:00Z"))
        assertEquals(listOf("seen"), StreakStatus.pickClips(clips, window))
        assertEquals(listOf("seen", "late"), StreakStatus.pickClips(clips, window, wide))
        assertEquals(listOf("late"), StreakStatus.pickClips(clips.take(1), window, wide))
    }

    @Test fun `a clip counts once played to its end`() {
        assertTrue(StreakStatus.clipWatched(30_000, 30_000))
        assertTrue(StreakStatus.clipWatched(29_000, 30_500)) // a tick short
        assertFalse(StreakStatus.clipWatched(5_000, 30_000)) // skipped to the end
        assertFalse(StreakStatus.clipWatched(5_000, androidx.media3.common.C.TIME_UNSET))
    }
}

class AfterStreamReadTest {
    private val hour = 3_600_000L
    private val session = StreakSession(100 * hour, 103 * hour, listOf("s1"))

    @Test fun `a read that learnt nothing keeps the stored answer`() {
        // No streak in the plain answer and none read with suspended ones: nothing to store.
        assertNull(AfterStream.read("s1", 0, active = 0, all = null))
        assertNull(AfterStream.read(null, 0, active = 3, all = null))
        assertEquals(AfterStream.Outcome.Intact, AfterStream.read("s1", 0, active = 3, all = null)?.outcome)
        assertEquals(AfterStream.Outcome.Lost, AfterStream.read("s1", 0, active = 0, all = 0)?.outcome)
    }

    @Test fun `Twitch is asked only once its answer is used`() {
        val unconfirmed = StreakStatus.Unconfirmed(3)
        val soon = session.lastSeenMillis + WatchStreaks.NEW_STREAK_GAP_MS - 1
        assertFalse(WatchStreaks.asksAfterStream(unconfirmed, session, soon))
        assertTrue(WatchStreaks.asksAfterStream(unconfirmed, session, soon + 1))
        assertFalse(WatchStreaks.asksAfterStream(StreakStatus.Kept(3), session, soon + 1))
    }
}
