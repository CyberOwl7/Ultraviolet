package app.ultraviolet.ui.channel

import androidx.compose.ui.unit.sp
import app.ultraviolet.twitch.chat.ChatMessage
import app.ultraviolet.twitch.chat.Fragment
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatTextTest {
    @Test fun `an event card's message shows its emotes as images`() {
        val fragments = listOf(Fragment.Text("5 months "), Fragment.Emote("Kappa", "25", animated = false), Fragment.Text(" yay"))
        val m = ChatMessage(
            id = "n1", channelId = "100", userId = "u1", login = "u1", displayName = "U1", color = "",
            badges = emptyList(), fragments = fragments, text = "5 months Kappa yay", messageType = "text", bits = 0,
            reply = null, sourceChannelId = null, timestamp = "2026-11-27T10:00:00Z", sourceMessageId = null, rewardId = null,
        )
        val (text, inline) = buildMessageText(m, 14.sp, dark = true)
        assertEquals("5 months Kappa yay", text.text)
        assertTrue("e:t:25" in inline)
    }
}
