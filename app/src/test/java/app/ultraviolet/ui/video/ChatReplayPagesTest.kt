package app.ultraviolet.ui.video

import app.ultraviolet.twitch.chat.ChatMessage
import app.ultraviolet.twitch.publicapi.ReplayComment
import app.ultraviolet.ui.channel.ChatLine
import org.junit.Assert.assertEquals
import org.junit.Test

class ChatReplayPagesTest {
    private fun comment(id: String, at: Int = 0) = ReplayComment(
        at,
        ChatMessage(
            id = id, channelId = "1", userId = "2", login = "a", displayName = "A", color = "", badges = emptyList(), fragments = emptyList(),
            text = "hi", messageType = "text", bits = 0, reply = null, sourceChannelId = null, timestamp = "2026-11-25T10:00:00Z",
        ),
    )

    @Test fun `what a page repeats isn't added again`() {
        val shown = listOf(ChatLine.Message(comment("a").message, deleted = false, mentionsMe = false))
        val ahead = listOf(comment("b"))
        val page = listOf("a", "b", "c", "c", "", "").map { comment(it) }
        assertEquals(listOf("c", "", ""), newComments(page, ahead, shown).map { it.message.id })
    }
}
