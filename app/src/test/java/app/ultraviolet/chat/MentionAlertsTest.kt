package app.ultraviolet.chat

import app.ultraviolet.twitch.chat.ChatMessage
import app.ultraviolet.twitch.chat.Fragment
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MentionAlertsTest {
    private fun message(from: String, fragments: List<Fragment>, reply: ChatMessage.Reply? = null) = ChatMessage(
        id = "1", channelId = "c", userId = "u", login = from, displayName = from, color = "", badges = emptyList(),
        fragments = fragments, text = fragments.joinToString("") { it.text }, messageType = "text", bits = 0,
        reply = reply, sourceChannelId = null, timestamp = "",
    )

    @Test
    fun atMentionInAnyCase() {
        assertTrue(MentionAlerts.mentions(message("bob", listOf(Fragment.Text("hi "), Fragment.Mention("@Me", "", "me"))), "me"))
        assertFalse(MentionAlerts.mentions(message("bob", listOf(Fragment.Mention("@other", "", "other"))), "me"))
    }

    @Test
    fun replyToMe() {
        assertTrue(MentionAlerts.mentions(message("bob", listOf(Fragment.Text("yes")), ChatMessage.Reply("p", "ME", "q")), "me"))
    }

    @Test
    fun ownMessagesDoNotCount() {
        assertFalse(MentionAlerts.mentions(message("me", listOf(Fragment.Mention("@me", "", "me"))), "me"))
    }
}
