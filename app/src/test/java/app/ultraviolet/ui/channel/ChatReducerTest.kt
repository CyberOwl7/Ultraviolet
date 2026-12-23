package app.ultraviolet.ui.channel

import app.ultraviolet.twitch.chat.ChatEvent
import app.ultraviolet.twitch.chat.ChatMessage
import app.ultraviolet.twitch.chat.Fragment
import app.ultraviolet.twitch.chat.NoticeCategory
import app.ultraviolet.twitch.chat.NoticeInfo
import app.ultraviolet.twitch.helix.Redemption
import app.ultraviolet.twitch.stream.StreamEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatReducerTest {
    private val lines = mutableListOf<ChatLine>()
    private val reducer = ChatReducer(lines)

    private fun msg(
        id: String,
        user: String = "u1",
        text: String = "hi",
        at: String = "2026-11-25T10:00:00Z",
        reward: String? = null,
        room: String = "100",
        source: String? = null,
        sourceId: String? = null,
    ) = ChatMessage(
        id = id, channelId = room, userId = user, login = "login$user", displayName = "User$user", color = "",
        badges = emptyList(), fragments = listOf(Fragment.Text(text)), text = text, messageType = "text", bits = 0,
        reply = null, sourceChannelId = source, timestamp = at, sourceMessageId = sourceId, rewardId = reward,
    )

    private fun messages() = lines.filterIsInstance<ChatLine.Message>()

    @Test fun `chatter flags reach their message whether they come before or after it`() {
        reducer.apply(ChatEvent.Message(msg("a")))
        reducer.apply(ChatEvent.MessageFlags("a", firstMessage = true, returningChatter = false))
        reducer.apply(ChatEvent.MessageFlags("b", firstMessage = false, returningChatter = true))
        reducer.apply(ChatEvent.Message(msg("b", user = "u2")))
        val (a, b) = messages().map { it.message }
        assertTrue(a.isFirstTimeChat)
        assertTrue(b.returningChatter && !b.isFirstTimeChat)
        assertEquals(ChatHighlight.FirstTime, ChatHighlight.of(a, mentionsMe = false))
        assertEquals(ChatHighlight.Mention, ChatHighlight.of(a, mentionsMe = true))
        assertEquals(ChatHighlight.Returning, ChatHighlight.of(b, mentionsMe = false))
        assertEquals(null, ChatHighlight.of(msg("c"), mentionsMe = false))
        assertEquals(ChatHighlight.FirstTime, ChatHighlight.of(msg("d").copy(messageType = "user_intro"), mentionsMe = false))
    }

    @Test fun `the same message is never added twice`() {
        reducer.apply(ChatEvent.Message(msg("a")))
        reducer.apply(ChatEvent.Message(msg("a")))
        assertEquals(1, lines.size)
    }

    @Test fun `repeated redemptions of one viewer stack, others don't`() {
        reducer.apply(ChatEvent.Message(msg("1", reward = "r", at = "2026-11-25T10:00:00Z")))
        reducer.apply(ChatEvent.Message(msg("2", reward = "r", at = "2026-11-25T10:00:10Z")))
        reducer.apply(ChatEvent.Message(msg("3", reward = "r", user = "u2", at = "2026-11-25T10:00:11Z")))
        reducer.apply(ChatEvent.Message(msg("4", reward = "r", at = "2026-11-25T10:00:20Z")))
        assertEquals(listOf(1, 3), messages().map { it.count })
        // The stack moves to the bottom when it grows.
        assertEquals(listOf("u2", "u1"), messages().map { it.message.userId })
        // Long after: a new row.
        reducer.apply(ChatEvent.Message(msg("5", reward = "r", at = "2026-11-25T10:30:00Z")))
        assertEquals(3, messages().size)
        reducer.stackRedemptions = false
        reducer.apply(ChatEvent.Message(msg("6", reward = "r", at = "2026-11-25T10:30:01Z")))
        assertEquals(4, messages().size)
    }

    @Test fun `a deleted copy leaves its stack, the last one is struck through`() {
        for (i in 1..3) reducer.apply(ChatEvent.Message(msg("$i", reward = "r", at = "2026-11-25T10:00:0${i}Z")))
        reducer.apply(ChatEvent.MessageDeleted("2"))
        assertEquals(listOf(2), messages().map { it.count })
        reducer.apply(ChatEvent.MessageDeleted("1"))
        assertEquals("3", messages().single().message.id)
        assertFalse(messages().single().deleted)
        reducer.apply(ChatEvent.MessageDeleted("3"))
        assertTrue(messages().single().deleted)
    }

    @Test fun `a timeout strikes a whole stack through`() {
        for (i in 1..3) reducer.apply(ChatEvent.Message(msg("$i", reward = "r", at = "2026-11-25T10:00:0${i}Z")))
        reducer.apply(ChatEvent.UserCleared("u1"))
        assertEquals(3, messages().single().count)
        assertTrue(messages().single().deleted)
    }

    @Test fun `deletes match the shared chat source id and timeouts stay in their room`() {
        reducer.apply(ChatEvent.Message(msg("local", sourceId = "orig", source = "200")))
        reducer.apply(ChatEvent.Message(msg("b", user = "u2", room = "100")))
        reducer.apply(ChatEvent.Message(msg("c", user = "u2", room = "300")))
        reducer.apply(ChatEvent.MessageDeleted("orig"))
        assertTrue(messages()[0].deleted)
        reducer.apply(ChatEvent.UserCleared("u2"), roomId = "300")
        assertEquals(listOf(true, false, true), messages().map { it.deleted })
    }

    @Test fun `notices become cards, community gifts collect their gifts, dismissed stay gone`() {
        val info = NoticeInfo(NoticeCategory.COMMUNITY_GIFT, channelId = "100", userId = "g", params = mapOf("total" to "2"))
        reducer.apply(ChatEvent.Notice("n1", "community_sub_gift", "G gifts 2", null, info))
        for ((i, r) in listOf("A", "B", "C").withIndex()) {
            reducer.apply(
                ChatEvent.Notice("g$i", "sub_gift", "G gifted to $r", null, NoticeInfo(NoticeCategory.GIFT, channelId = "100", userId = "g", params = mapOf("recipient" to r))),
            )
        }
        val cards = lines.filterIsInstance<ChatEventLine>()
        assertEquals(listOf("A", "B"), cards[0].recipients)
        assertEquals(2, cards.size) // the third gift is more than the community gift announced
        reducer.dismiss(cards[0].key)
        reducer.apply(ChatEvent.Notice("n1", "community_sub_gift", "G gifts 2", null, info))
        assertEquals(1, lines.filterIsInstance<ChatEventLine>().size)
    }

    @Test fun `with cards off a notice is a system line plus its message`() {
        reducer.eventCards = false
        reducer.apply(ChatEvent.Notice("n", "resub", "x resubscribed", msg("m"), NoticeInfo(NoticeCategory.RESUB)))
        assertTrue(lines[0] is ChatLine.System)
        assertTrue(lines[1] is ChatLine.Message)
    }

    @Test fun `with cards off a backfilled notice does not repeat a message history already shows`() {
        reducer.eventCards = false
        // History lists a notice's message as a plain message (ChatHistory), and tells the reducer.
        lines += ChatLine.Message(msg("m"), deleted = false, mentionsMe = false, historical = true)
        reducer.noteShown(listOf("m"))
        reducer.apply(ChatEvent.Backfill(listOf(ChatEvent.Notice("n", "resub", "x resubscribed", msg("m"), NoticeInfo(NoticeCategory.RESUB)))))
        assertEquals(1, messages().size)
        assertEquals(lines.size, lines.map { it.key }.toSet().size) // the list's keys stay unique
    }

    @Test fun `backfill puts missed messages in time order and skips known ones`() {
        reducer.apply(ChatEvent.Message(msg("a", at = "2026-11-25T10:00:00Z")))
        reducer.apply(ChatEvent.Message(msg("d", at = "2026-11-25T10:05:00Z")))
        val added = reducer.apply(
            ChatEvent.Backfill(
                listOf(
                    ChatEvent.Message(msg("a", at = "2026-11-25T10:00:00Z")),
                    ChatEvent.Message(msg("b", at = "2026-11-25T10:01:00Z")),
                    ChatEvent.Message(msg("c", at = "2026-11-25T10:02:00Z")),
                    ChatEvent.MessageDeleted("b"),
                ),
            ),
        )
        assertEquals(listOf("b", "c"), added.map { it.id })
        assertEquals(listOf("a", "b", "c", "d"), messages().map { it.message.id })
        assertTrue(messages()[1].deleted)
    }

    @Test fun `own channel redemptions stack`() {
        fun redeem(id: String, at: String) = ChatEvent.ChannelActivity(
            StreamEvent.RedemptionAdded(Redemption(id, userId = "u", userName = "U", redeemedAt = at, reward = Redemption.Reward("r", "Hydrate", cost = 100)), at),
        )
        reducer.apply(redeem("1", "2026-11-25T10:00:00Z"), roomId = "100")
        reducer.apply(redeem("2", "2026-11-25T10:00:30Z"), roomId = "100")
        val line = lines.single() as ChatRedemptionLine
        assertEquals(2, line.count)
        assertEquals("100", line.channelId)
    }

    @Test fun `connection status and backfill notes`() {
        val system = mutableListOf<String>()
        val feed = ChatFeed(lines) { text, _ -> system += text }
        feed.apply(ChatEvent.Connected)
        assertEquals(ChatStatus.Connected, feed.status.value)
        feed.apply(ChatEvent.Reconnecting("Network lost"))
        feed.apply(ChatEvent.Reconnecting("Network lost")) // backoff steps: one note only
        assertTrue(feed.status.value is ChatStatus.Reconnecting)
        feed.apply(ChatEvent.Connected)
        assertEquals(ChatStatus.Reconnected(0), feed.status.value)
        feed.apply(ChatEvent.Backfill(listOf(ChatEvent.Message(msg("x")))))
        assertEquals(ChatStatus.Reconnected(1), feed.status.value)
        feed.settle()
        assertEquals(ChatStatus.Connected, feed.status.value)
        assertEquals(4, system.size)
        assertFalse(system.any { it.isBlank() })
    }

    @Test fun `back after chat was let go in the background, it says so and that it is connected again`() {
        val system = mutableListOf<String>()
        val feed = ChatFeed(lines) { text, _ -> system += text }
        feed.apply(ChatEvent.Connected)
        feed.letGo()
        assertTrue(feed.status.value is ChatStatus.Reconnecting)
        feed.apply(ChatEvent.Connected)
        feed.apply(ChatEvent.Backfill(listOf(ChatEvent.Message(msg("x")))))
        assertEquals(ChatStatus.Reconnected(1), feed.status.value)
        assertEquals(
            listOf("Connected to chat", "Chat disconnected while the app was in the background", "Reconnected to chat", "1 missed message filled in"),
            system,
        )
    }
}
