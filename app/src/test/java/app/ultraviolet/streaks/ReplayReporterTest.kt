package app.ultraviolet.streaks

import app.ultraviolet.twitch.spade.MinuteWatched.Moment
import org.junit.Assert.assertEquals
import org.junit.Test

class ReplayReporterTest {
    private fun moments(seconds: Int, clip: Boolean) =
        (0 until seconds).flatMap { s -> ReplayReporter.moments(s, clip).map { s to it } }

    @Test fun `a save's six minutes tell Twitch of more than the five it asks for`() {
        val all = moments((StreakStatus.SAVE_WATCH_MS / 1000).toInt(), clip = false)
        assertEquals(listOf(0 to Moment.Start), all.filter { it.second == Moment.Start })
        assertEquals(listOf(5, 15, 45), all.filter { it.second == Moment.Seconds }.map { it.first })
        assertEquals(listOf(15, 75, 135, 195, 255, 315), all.filter { it.second == Moment.Minute }.map { it.first })
    }

    @Test fun `a clip is reported within its first seconds`() {
        assertEquals(listOf(0 to Moment.Start, 5 to Moment.Seconds, 9 to Moment.Minute), moments(12, clip = true))
    }
}
