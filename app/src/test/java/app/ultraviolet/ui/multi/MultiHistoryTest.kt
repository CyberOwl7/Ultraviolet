package app.ultraviolet.ui.multi

import app.ultraviolet.twitch.chat.ChatEvent
import app.ultraviolet.twitch.chat.ChatMessage
import app.ultraviolet.twitch.chat.Fragment
import app.ultraviolet.twitch.chat.NoticeCategory
import app.ultraviolet.twitch.chat.NoticeInfo
import app.ultraviolet.ui.channel.ChatEventLine
import app.ultraviolet.ui.channel.ChatFeed
import app.ultraviolet.ui.channel.ChatLine
import app.ultraviolet.ui.channel.roomId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MultiHistoryTest {
    private val lines = mutableListOf<ChatLine>()
    private val feed = ChatFeed(lines) { _, _ -> }

    private fun at(second: Int) = "2026-12-23T10:00:%02dZ".format(second)

    private fun msg(id: String, room: String, second: Int) = ChatMessage(
        id = id, channelId = room, userId = "u", login = "u", displayName = "U", color = "", badges = emptyList(),
        fragments = listOf(Fragment.Text("hi")), text = "hi", messageType = "text", bits = 0, reply = null, sourceChannelId = null, timestamp = at(second),
    )

    private fun sub(id: String, room: String, second: Int, message: ChatMessage? = null) =
        ChatEvent.Notice(id, "resub", "sub $id", message, NoticeInfo(NoticeCategory.RESUB, channelId = room, timestamp = at(second)))

    private fun load(messages: List<ChatMessage>, notices: List<ChatEvent.Notice>, max: Int = 300) =
        MultiHistory.insert(lines, feed.freshWithNotices(feed.pastLines(messages.map { it to false }) { it }, notices), max)

    private fun keys() = lines.map { it.key }

    @Test fun `each room's earlier subs join the block, in time order over the live chat`() {
        feed.apply(ChatEvent.Message(msg("live", "1", 40)), "1")
        val words = msg("a2", "1", 10)
        load(listOf(msg("a1", "1", 0), words, msg("a3", "1", 20)), listOf(sub("s1", "1", 10, words)))
        assertEquals(listOf("m:a1", "n:s1", "m:a3", MultiHistory.NOTE, "m:live"), keys())

        load(listOf(msg("b1", "2", 5), msg("b2", "2", 15)), listOf(sub("s2", "2", 12)))
        assertEquals(listOf("m:a1", "m:b1", "n:s1", "n:s2", "m:b2", "m:a3", MultiHistory.NOTE, "m:live"), keys())
        assertEquals("2", (lines[3] as ChatEventLine).roomId)

        // Opened again: nothing twice.
        load(listOf(msg("b1", "2", 5), msg("b2", "2", 15)), listOf(sub("s2", "2", 12)))
        assertEquals(8, lines.size)
    }

    @Test fun `a sub deleted since stays deleted when another room's messages arrive`() {
        val words = msg("a2", "1", 10)
        load(listOf(msg("a1", "1", 0), words), listOf(sub("s1", "1", 10, words)))
        feed.apply(ChatEvent.MessageDeleted("a2"), "1")
        load(listOf(msg("b1", "2", 5)), emptyList())
        assertEquals(listOf("m:a1", "m:b1", "n:s1", MultiHistory.NOTE), keys())
        assertTrue((lines[2] as ChatEventLine).deleted)
    }

    @Test fun `subs missed while the chat was hidden go among the live messages`() {
        load(listOf(msg("a1", "1", 0)), emptyList())
        feed.apply(ChatEvent.Message(msg("l1", "1", 20)), "1")
        feed.apply(ChatEvent.Message(msg("l2", "1", 40)), "1")
        load(listOf(msg("a1", "1", 0), msg("l1", "1", 20), msg("g1", "1", 35)), listOf(sub("s0", "1", 5), sub("s1", "1", 30)))
        assertEquals(listOf("m:a1", "n:s0", MultiHistory.NOTE, "m:l1", "n:s1", "m:g1", "m:l2"), keys())
        assertFalse((lines[5] as ChatLine.Message).historical)
    }

    @Test fun `with event cards off, the sentence and then the message`() {
        feed.reducer.eventCards = false
        val words = msg("a2", "1", 10)
        load(listOf(msg("a1", "1", 0), words, msg("a3", "1", 20)), listOf(sub("s1", "1", 10, words)))
        load(listOf(msg("b1", "2", 15)), emptyList())
        assertEquals(listOf("m:a1", "n:s1", "m:a2", "m:b1", "m:a3", MultiHistory.NOTE), keys())
    }

    @Test fun `no more earlier lines than asked for, the newest ones`() {
        load(listOf(msg("a1", "1", 0), msg("a2", "1", 10)), listOf(sub("s1", "1", 5)), max = 2)
        assertEquals(listOf("n:s1", "m:a2", MultiHistory.NOTE), keys())
    }
}
