package app.ultraviolet.ui.streaks

import app.ultraviolet.streaks.StreakEvent
import app.ultraviolet.streaks.StreakEvent.Kind
import app.ultraviolet.streaks.StreakRecord
import app.ultraviolet.streaks.StreakStatus
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneOffset

class StreakGroupsTest {
    private val day = 24 * 60 * 60_000L
    private val t = 1_800_000_000_000L // 2027-01-15, 08:00 UTC

    private fun record(id: String, count: Int?, status: StreakStatus? = null, events: List<StreakEvent> = emptyList()) =
        StreakRecord(id, id, id, count, count, null, null, status, events)

    @Test fun `what can be lost comes first, longest streaks first in each group`() {
        val groups = StreakGroup.list(
            listOf(
                record("gone", null), record("short", 2), record("long", 9), record("kept", 4, StreakStatus.Kept(4)),
                record("live", 3, StreakStatus.AtRisk(3)), record("missed", 7, StreakStatus.Missed(7, "s", t)),
            ),
        )
        assertEquals(
            listOf(
                StreakGroup.ToWatch to listOf("missed", "live"), StreakGroup.Safe to listOf("kept"),
                StreakGroup.Waiting to listOf("long", "short"), StreakGroup.None to listOf("gone"),
            ),
            groups.map { (g, list) -> g to list.map { it.channelId } },
        )
    }

    @Test fun `the history tells what each count means`() {
        val events = listOf(
            StreakEvent(t, Kind.Counted, 4), StreakEvent(t + day, Kind.Counted, 5, 450), StreakEvent(t + 2 * day, Kind.Counted, null, 450),
            StreakEvent(t + 3 * day, Kind.Missed, 5), StreakEvent(t + 3 * day + 1, Kind.Saved, 5), StreakEvent(t + 4 * day, Kind.Ended, 5),
            StreakEvent(t + 5 * day, Kind.Counted, 6), StreakEvent(t + 6 * day, Kind.Counted, 2),
        )
        val r = record("a", 2, events = events)
        assertEquals(
            listOf(HistoryText.Reached, HistoryText.Reached, HistoryText.Kept, HistoryText.Missed, HistoryText.Saved, HistoryText.Ended, HistoryText.Started, HistoryText.Started),
            events.indices.map { HistoryLine(r, it).text },
        )
        assertEquals(listOf(4, 5, 0, 6, 2), countsOverTime(events, 30))
        assertEquals(listOf(6, 2), countsOverTime(events, 2))
    }

    @Test fun `days and their events run from the newest, all channels together`() {
        val a = record("a", 2, events = listOf(StreakEvent(t, Kind.Counted, 1), StreakEvent(t + day, Kind.Counted, 2)))
        val b = record("b", 7, events = listOf(StreakEvent(t + 1, Kind.Counted, 7)))
        assertEquals(
            listOf(LocalDate.of(2027, 1, 16) to listOf("a" to 1), LocalDate.of(2027, 1, 15) to listOf("b" to 0, "a" to 0)),
            historyByDay(listOf(a, b), ZoneOffset.UTC).map { (d, lines) -> d to lines.map { it.record.channelId to it.index } },
        )
    }
}
