package app.ultraviolet.notify

import app.ultraviolet.twitch.helix.ChannelSchedule
import app.ultraviolet.twitch.helix.ScheduleSegment
import app.ultraviolet.twitch.helix.ScheduleVacation
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.Instant

class ScheduleRemindersTest {
    private val at = Instant.parse("2026-12-25T18:00:00Z").toEpochMilli()

    private fun segment(id: String, start: String, canceledUntil: String? = null) = ScheduleSegment(id, start, title = "New title", canceledUntil = canceledUntil)

    private fun check(vararg segments: ScheduleSegment, id: String = "a", vacation: ScheduleVacation? = null) =
        ScheduleReminders.check(ChannelSchedule(segments.toList(), vacation = vacation), at, id, now = at)

    @Test fun `a stream still planned is told, under its title now`() {
        assertEquals(Planned.Now("New title"), check(segment("a", "2026-12-25T18:00:00Z")))
        // Set before reminders knew the stream's ID.
        assertEquals(Planned.Now("New title"), check(segment("a", "2026-12-25T18:00:00Z"), id = ""))
    }

    @Test fun `a stream moved later is told then, one moved forward now`() {
        assertEquals(Planned.Later(at + 2 * 3600_000L, "New title"), check(segment("a", "2026-12-25T20:00:00Z")))
        assertEquals(Planned.Now("New title"), check(segment("a", "2026-12-25T17:00:00Z")))
    }

    @Test fun `a stream cancelled, gone or during a vacation isn't told`() {
        assertEquals(Planned.Cancelled, check(segment("a", "2026-12-25T18:00:00Z", canceledUntil = "2026-12-25T20:00:00Z")))
        assertEquals(Planned.Cancelled, check(segment("b", "2026-12-26T18:00:00Z")))
        assertEquals(Planned.Cancelled, ScheduleReminders.check(null, at, "a", now = at))
        val away = ScheduleVacation("2026-12-24T00:00:00Z", "2026-12-28T00:00:00Z")
        assertEquals(Planned.Cancelled, check(segment("a", "2026-12-25T18:00:00Z"), vacation = away))
    }
}
