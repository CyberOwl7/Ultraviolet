package app.ultraviolet.ui.channel

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PowerUpLabelTest {
    @Test fun `message types name their power-up`() {
        assertEquals("SEND_HIGHLIGHTED_MESSAGE", powerUpOf("channel_points_highlighted"))
        assertEquals("SINGLE_MESSAGE_BYPASS_SUB_MODE", powerUpOf("channel_points_sub_only"))
        assertEquals("GIGANTIFY_AN_EMOTE", powerUpOf("power_ups_gigantified_emote"))
        assertEquals("MESSAGE_EFFECT", powerUpOf("power_ups_message_effect"))
        assertNull(powerUpOf("text"))
        assertNull(powerUpOf("user_intro"))
    }

    @Test fun `price from the message's Bits, else the channel's, never a guess`() {
        val prices = mapOf("SEND_HIGHLIGHTED_MESSAGE" to PowerUpPrice(points = 150), "GIGANTIFY_AN_EMOTE" to PowerUpPrice(bits = 50))
        assertEquals(PowerUpPrice(points = 150), powerUpPrice("SEND_HIGHLIGHTED_MESSAGE", 0, prices))
        assertEquals(PowerUpPrice(bits = 50), powerUpPrice("GIGANTIFY_AN_EMOTE", 0, prices))
        assertEquals(PowerUpPrice(bits = 75), powerUpPrice("GIGANTIFY_AN_EMOTE", 75, prices))
        assertNull(powerUpPrice("MESSAGE_EFFECT", 0, prices))
        assertNull(powerUpPrice("SINGLE_MESSAGE_BYPASS_SUB_MODE", 0, prices))
    }
}
