package app.ultraviolet.chat

import app.ultraviolet.twitch.chat.ChatMessage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatQueryTest {
    private fun msg(id: String, text: String, login: String = "viewer") = ChatMessage(
        id = id, channelId = "c", userId = "u", login = login, displayName = login.replaceFirstChar { it.uppercase() },
        color = "", badges = emptyList(), fragments = emptyList(), text = text, messageType = "text", bits = 0,
        reply = null, sourceChannelId = null, timestamp = "2026-12-13T00:00:00Z",
    )

    private val log = listOf(
        msg("1", "what song is this"),
        msg("2", "Song name please", login = "alice"),
        msg("3", "gg"),
        msg("4", "the SONG is great", login = "alice"),
    )

    @Test fun `all words, any case, newest first`() {
        assertEquals(listOf("4", "2", "1"), ChatQuery.search(log, ChatQuery.parse("song")).map { it.id })
        assertEquals(listOf("4", "1"), ChatQuery.search(log, ChatQuery.parse("is song")).map { it.id })
    }

    @Test fun `from a chatter`() {
        assertEquals(listOf("4", "2"), ChatQuery.search(log, ChatQuery.parse("from:@Alice")).map { it.id })
        assertEquals(listOf("4"), ChatQuery.search(log, ChatQuery.parse("great from:alice")).map { it.id })
    }

    @Test fun `an empty query finds nothing`() {
        assertTrue(ChatQuery.search(log, ChatQuery.parse("   ")).isEmpty())
    }
}
