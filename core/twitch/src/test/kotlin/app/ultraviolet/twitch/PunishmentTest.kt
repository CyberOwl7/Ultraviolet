package app.ultraviolet.twitch

import app.ultraviolet.twitch.moderation.Punishment
import app.ultraviolet.twitch.moderation.with
import app.ultraviolet.twitch.moderation.without
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PunishmentTest {
    private fun of(user: String, seconds: Int?, at: Long, channel: String = "7") = Punishment(channel, "5", user, "User$user", seconds, at)

    @Test fun `newest first, one per user and channel`() {
        val list = emptyList<Punishment>().with(of("a", 600, 1_000)).with(of("b", null, 2_000)).with(of("a", null, 3_000)).with(of("a", null, 4_000, channel = "8"))
        assertEquals(listOf("8" to "a", "7" to "a", "7" to "b"), list.map { it.channelId to it.userId })
        assertEquals(null, list[1].seconds)
    }

    @Test fun `timeouts that are over go, bans stay`() {
        assertTrue(of("a", 60, 0).lastsAt(59_999))
        assertFalse(of("a", 60, 0).lastsAt(60_000))
        val list = emptyList<Punishment>().with(of("a", 60, 0)).with(of("b", null, 1)).with(of("c", 60, 100_000))
        assertEquals(listOf("c", "b"), list.map { it.userId })
        // Two weeks, Twitch's longest, still counts right.
        assertTrue(of("a", 1_209_600, 0).lastsAt(1_209_599_999))
    }

    @Test fun `lifted in one channel only`() {
        val list = emptyList<Punishment>().with(of("a", null, 1)).with(of("a", null, 2, channel = "8"))
        assertEquals(listOf("8"), list.without("7", "a").map { it.channelId })
    }
}
