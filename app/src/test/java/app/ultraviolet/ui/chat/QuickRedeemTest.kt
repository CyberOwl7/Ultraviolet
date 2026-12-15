package app.ultraviolet.ui.chat

import app.ultraviolet.twitch.publicapi.ChannelPoints
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class QuickRedeemTest {
    private fun reward(cost: Long, text: Boolean = false) = ChannelPoints.Reward("r", "Hi", cost, "", inputRequired = text)

    @Test fun `one tap up to the limit, never for a reward that asks for a text`() {
        assertTrue(canSkipAsking(reward(500), 500))
        assertTrue(canSkipAsking(reward(1), 500))
        assertFalse(canSkipAsking(reward(501), 500))
        assertFalse(canSkipAsking(reward(100, text = true), 500))
        assertFalse(canSkipAsking(reward(1), 0))
    }
}
