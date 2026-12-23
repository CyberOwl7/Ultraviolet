package app.ultraviolet.shouts

import app.ultraviolet.R
import app.ultraviolet.twitch.gql.ShoutAccess
import app.ultraviolet.twitch.gql.ShoutReactions
import app.ultraviolet.twitch.gql.ShoutResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ShoutsTest {
    private val none = ShoutAccess("1", hasReceived = false, unread = 0, canSend = false)

    @Test
    fun `shows only for accounts that have Shouts`() {
        assertFalse(Shouts.shown(null))
        assertFalse(Shouts.shown(none))
        assertTrue(Shouts.shown(none.copy(hasReceived = true)))
        assertTrue(Shouts.shown(none.copy(canSend = true)))
    }

    @Test
    fun `a reaction is added and taken back`() {
        val before = ShoutReactions(counts = mapOf("LOVE" to 2))
        val added = Shouts.toggled(before, "HYPE")
        assertEquals(mapOf("LOVE" to 2, "HYPE" to 1), added.counts)
        assertEquals(setOf("HYPE"), added.mine)
        assertEquals(before, Shouts.toggled(added, "HYPE"))
    }

    @Test
    fun `a lost answer isn't called a refusal`() {
        assertEquals(R.string.shouts_error_unknown, Shouts.problem(ShoutResult.Failed("timeout")))
        assertEquals(R.string.shouts_error_automod, Shouts.problem(ShoutResult.Refused("AUTOMOD_REJECTED")))
        assertEquals(R.string.shouts_error_other, Shouts.problem(ShoutResult.Refused("SOMETHING_NEW")))
    }
}
