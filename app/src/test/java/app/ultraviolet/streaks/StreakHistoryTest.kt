package app.ultraviolet.streaks

import app.ultraviolet.streaks.StreakEvent.Kind
import org.junit.Assert.assertEquals
import org.junit.Test

class StreakHistoryTest {
    private val min = 60_000L
    private val hour = 60 * min
    private val t = 1_800_000_000_000L
    private val session = StreakSession(t - 3 * hour, t, listOf("s1"))

    private fun counted(at: Long, count: Int?, points: Long? = null) = StreakEvent(at, Kind.Counted, count, points)

    @Test fun `events survive being stored`() {
        val events = listOf(counted(t, 5, 350), counted(t + 1, null, 400), StreakEvent(t + 2, Kind.Missed, 5), StreakEvent(t + 3, Kind.Ended))
        assertEquals(events, StreakHistory.decode(StreakHistory.encode(events)))
        assertEquals(emptyList<StreakEvent>(), StreakHistory.decode(""))
        assertEquals(listOf(counted(t, 5)), StreakHistory.decode("$t:c:5:,$t:x:1:,nonsense"))
    }

    @Test fun `only the newest events are stored`() {
        val events = (1..StreakHistory.KEEP + 5).map { counted(t + it, it) }
        assertEquals(events.drop(5), StreakHistory.decode(StreakHistory.encode(events)))
    }

    @Test fun `a changed count is an event, the same one isn't`() {
        val first = StreakHistory.counted(emptyList(), null, 3, t)
        assertEquals(listOf(counted(t, 3)), first)
        assertEquals(first, StreakHistory.counted(first, 3, 3, t + hour))
        assertEquals(emptyList<StreakEvent>(), StreakHistory.counted(emptyList(), null, 0, t))
        assertEquals(first + StreakEvent(t + hour, Kind.Ended, 3), StreakHistory.counted(first, 3, 0, t + hour))
    }

    @Test fun `an end that is taken back wasn't one`() {
        val five = listOf(counted(t, 5))
        val ended = StreakHistory.counted(five, 5, 0, t + hour)
        assertEquals(five, StreakHistory.counted(ended, 0, 5, t + 2 * hour))
        assertEquals(five + counted(t + 2 * hour, 6), StreakHistory.counted(ended, 0, 6, t + 2 * hour))
        // A new streak.
        assertEquals(ended + counted(t + 2 * hour, 1), StreakHistory.counted(ended, 0, 1, t + 2 * hour))
        assertEquals(ended + counted(t + 200 * hour, 6), StreakHistory.counted(ended, 0, 6, t + 200 * hour))
    }

    @Test fun `a streak of one that starts over is told`() {
        val ended = StreakHistory.counted(listOf(counted(t, 1)), 1, 0, t + hour)
        assertEquals(ended + counted(t + 2 * hour, 1), StreakHistory.counted(ended, 0, 1, t + 2 * hour))
    }

    @Test fun `the bonus and its count are one event`() {
        val five = listOf(counted(t, 5))
        val bonus = StreakHistory.kept(five, 350, t + 24 * hour)
        assertEquals(five + counted(t + 24 * hour, 6, 350), StreakHistory.counted(bonus, 5, 6, t + 24 * hour + 5 * min))
        // The count was read just before the bonus came.
        val rose = StreakHistory.counted(five, 5, 6, t + 24 * hour)
        assertEquals(five + counted(t + 24 * hour, 6, 350), StreakHistory.kept(rose, 350, t + 24 * hour + min))
        // Read on joining, then the bonus: that count is the last stream's.
        assertEquals(five + counted(t + 10 * min, null, 350), StreakHistory.kept(five, 350, t + 10 * min))
    }

    @Test fun `a missed stream is told once, then its save`() {
        val five = listOf(counted(t - 3 * hour, 5))
        val soon = AfterStream("s1", t + 10 * min, 0, 5)
        assertEquals(five, StreakHistory.after(five, session, soon)) // may not be over yet
        val missed = StreakHistory.after(five, session, soon.copy(readAtMillis = t + hour))
        assertEquals(five + StreakEvent(t + hour, Kind.Missed, 5), missed)
        assertEquals(missed, StreakHistory.after(missed, session, soon.copy(readAtMillis = t + 2 * hour)))
        val saved = StreakHistory.after(missed, session, AfterStream("s1", t + 3 * hour, 5, null))
        assertEquals(missed + StreakEvent(t + 3 * hour, Kind.Saved, 5), saved)
        assertEquals(saved, StreakHistory.after(saved, session, AfterStream("s1", t + 4 * hour, 5, null)))
    }

    @Test fun `watched, or started over, isn't saved`() {
        val five = listOf(counted(t - 3 * hour, 5))
        assertEquals(five, StreakHistory.after(five, session, AfterStream("s1", t + hour, 6, null)))
        val missed = five + StreakEvent(t + hour, Kind.Missed, 5)
        assertEquals(missed, StreakHistory.after(missed, session, AfterStream("s1", t + 90 * hour, 1, null)))
        assertEquals(five, StreakHistory.after(five, session, AfterStream("other", t + hour, 0, 5)))
    }

    @Test fun `a suspended streak that read as none is missed, not ended`() {
        val five = listOf(counted(t - 3 * hour, 5))
        val ended = StreakHistory.counted(five, 5, 0, t + 10 * min)
        val missed = StreakHistory.after(ended, session, AfterStream("s1", t + hour, 0, 5))
        assertEquals(five + StreakEvent(t + hour, Kind.Missed, 5), missed)
        assertEquals(missed, StreakHistory.counted(missed, 0, 5, t + hour))
    }

    @Test fun `older records give a first history`() {
        assertEquals(emptyList<StreakEvent>(), StreakHistory.fromRecords(null, null))
        assertEquals(
            listOf(counted(t, 4), counted(t + 24 * hour, 5)),
            StreakHistory.fromRecords(CountState(t + 24 * hour, t + 25 * hour, t, 4, 5), t + 24 * hour + min),
        )
        assertEquals(
            listOf(counted(t, 4), StreakEvent(t + 24 * hour, Kind.Ended, 4)),
            StreakHistory.fromRecords(CountState(t + 24 * hour, t + 25 * hour, t, 4, 0), null),
        )
        assertEquals(listOf(counted(t, null)), StreakHistory.fromRecords(null, t))
        assertEquals(emptyList<StreakEvent>(), StreakHistory.fromRecords(CountState(0, 0, count = 3), null)) // no time to go by
    }
}
