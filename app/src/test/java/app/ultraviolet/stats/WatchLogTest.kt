package app.ultraviolet.stats

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate

class WatchLogTest {
    private val mon = LocalDate.of(2026, 12, 14)

    @Test fun `adding counts the total once and each channel, keeping names`() {
        val log = WatchLog()
            .add(mon, 60, mapOf("a" to WatchLog.Seen("A", "Chess", "1"), "b" to WatchLog.Seen("B")))
            .add(mon, 30, mapOf("a" to WatchLog.Seen()))
        val day = log.days.getValue("2026-12-14")
        assertEquals(90, day.total)
        assertEquals(WatchLog.Entry(90, "A", "Chess", "1"), day.channels["a"])
        assertEquals(60, day.channels.getValue("b").seconds)
        assertEquals(log, log.add(mon, 10, emptyMap()))
    }

    @Test fun `summary ranks channels and categories, counts days, runs and weekdays`() {
        val log = WatchLog()
            .add(mon, 100, mapOf("a" to WatchLog.Seen("A", "Chess", "1")))
            .add(mon.plusDays(1), 300, mapOf("b" to WatchLog.Seen("B", "Art", "2")))
            .add(mon.plusDays(2), 50, mapOf("a" to WatchLog.Seen("A", "Chess", "1")))
            .add(mon.plusDays(5), 10, mapOf("a" to WatchLog.Seen("A", "", "")))
            .add(mon.minusDays(30), 999, mapOf("z" to WatchLog.Seen("Z")))
        val s = WatchSummary.of(log, mon, mon.plusDays(6))
        assertEquals(460, s.totalSeconds)
        assertEquals(4, s.daysWatched)
        assertEquals(listOf("b", "a"), s.channels.map { it.login })
        assertEquals(160, s.channels[1].seconds)
        assertEquals(listOf("2" to 300L, "1" to 150L), s.categories.map { it.id to it.seconds })
        assertEquals(3, s.longestRun)
        assertEquals(listOf(100L, 300L, 50L, 0L, 0L, 10L, 0L), s.byWeekday)
    }

    @Test fun `trimming drops the oldest days past the number kept`() {
        val log = listOf(0L, 500L, 1L).fold(WatchLog()) { log, ago -> log.add(mon.minusDays(ago), 1, mapOf("a" to WatchLog.Seen())) }
        assertEquals(setOf("2026-12-14", "2026-12-13"), log.trimmed(2).days.keys)
        // Whatever today's date is taken for: a phone whose clock is years ahead keeps its history.
        assertEquals(log, log.trimmed(3))
    }
}
