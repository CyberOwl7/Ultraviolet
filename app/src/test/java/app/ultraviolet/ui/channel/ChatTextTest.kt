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

    @Test fun `a GIF is a picture on its own line, or its title when switched off`() {
        val gif = Fragment.Gif("[Yes GIF by A]", "x", "https://g/x.gif")
        val m = ChatMessage(
            id = "n2", channelId = "100", userId = "u1", login = "u1", displayName = "U1", color = "",
            badges = emptyList(), fragments = listOf(Fragment.Text("look "), gif, Fragment.Text(" nice")), text = "look [Yes GIF by A] nice",
            messageType = "text", bits = 0, reply = null, sourceChannelId = null, timestamp = "2026-11-27T10:00:00Z", sourceMessageId = null, rewardId = null,
        )
        val (text, inline) = buildMessageText(m, 14.sp, dark = true)
        assertEquals("look [Yes GIF by A]nice", text.text)
        // A paragraph as high as the picture: with chat's line height it would cover the lines above.
        val line = text.paragraphStyles.single()
        assertEquals("[Yes GIF by A]", text.text.substring(line.start, line.end))
        assertEquals(inline.getValue("chatgif:https://g/x.gif").placeholder.height, line.item.lineHeight)
        // Only a space between two GIFs doesn't make an empty line.
        assertEquals("[Yes GIF by A][Yes GIF by A]", buildMessageText(m.copy(fragments = listOf(gif, Fragment.Text(" "), gif)), 14.sp, dark = true).first.text)
        assertTrue("chatgif:https://g/x.gif" in inline)
        assertEquals("[Yes GIF by A]", buildMessageText(m.copy(fragments = listOf(gif)), 14.sp, dark = true).first.text)
        app.ultraviolet.emotes.GifPreviews.chatGifs = false
        try {
            val (plain, images) = buildMessageText(m, 14.sp, dark = true)
            assertEquals("look [Yes GIF by A] nice", plain.text)
            assertTrue(images.isEmpty())
        } finally {
            app.ultraviolet.emotes.GifPreviews.chatGifs = true
        }
    }
}
