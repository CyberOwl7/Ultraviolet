package app.ultraviolet.ui.channel

import app.ultraviolet.playback.notesToTell
import app.ultraviolet.playback.StreamNote
import app.ultraviolet.chat.ChatDisplayPrefs
import app.ultraviolet.language.EnglishTexts
import app.ultraviolet.twitch.chat.ChatEvent
import app.ultraviolet.twitch.chat.ChatMessage
import app.ultraviolet.twitch.chat.Fragment
import app.ultraviolet.twitch.chat.NoticeCategory
import app.ultraviolet.twitch.chat.NoticeInfo
import app.ultraviolet.twitch.chat.NoticeStacks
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

    @Test fun `messages without an ID all show, each with a key of its own`() {
        repeat(3) { reducer.apply(ChatEvent.Message(msg("", text = "hi $it"))) }
        assertEquals(3, lines.size)
        assertEquals(3, lines.map { it.key }.toSet().size)
        val first = messages().first()
        assertEquals(first.key, first.copy(deleted = true).key) // the row stays the same one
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

    @Test fun `a missed timeout removes only what came before it`() {
        reducer.apply(ChatEvent.Message(msg("before", at = "2026-11-25T10:00:00Z")))
        reducer.apply(ChatEvent.Message(msg("after", at = "2026-11-25T10:05:00Z")))
        val at = java.time.Instant.parse("2026-11-25T10:01:00Z").toEpochMilli()
        val user = messages().first().message.userId
        reducer.apply(ChatEvent.Backfill(listOf(ChatEvent.UserCleared(user, seconds = 60, atMillis = at))))
        assertEquals(listOf(true, false), messages().map { it.deleted })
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

    private fun powerUp(id: String, kind: String, input: String = "", at: String = "2026-11-25T10:00:00Z", cost: Long = 0, bits: Long? = 100) =
        ChatEvent.ChannelActivity(
            StreamEvent.RedemptionAdded(
                Redemption(id, userId = "u1", userName = "U", userInput = input, redeemedAt = at, reward = Redemption.Reward("r", "Hydrate", cost = cost)),
                at, kind = kind, bits = bits,
            ),
        )

    @Test fun `power-ups show, except the ones their message shows`() {
        reducer.apply(powerUp("1", "CELEBRATION"), roomId = "100")
        reducer.apply(powerUp("2", "CUSTOM"), roomId = "100")
        reducer.apply(powerUp("3", "GIGANTIFY_AN_EMOTE"), roomId = "100")
        reducer.apply(powerUp("4", "SEND_HIGHLIGHTED_MESSAGE"), roomId = "100")
        val shown = lines.map { it as ChatRedemptionLine }
        assertEquals(listOf("CELEBRATION", "CUSTOM"), shown.map { it.kind })
        assertEquals(listOf(100L, 100L), shown.map { it.bits })
    }

    @Test fun `a power-up with text shows once, whether its message comes before, after or not at all`() {
        reducer.apply(powerUp("1", "CUSTOM", input = "go"), roomId = "100")
        assertEquals("go", (lines.single() as ChatRedemptionLine).input)
        reducer.apply(ChatEvent.Message(msg("m1", text = "go", reward = "r", at = "2026-11-25T10:00:01Z")))
        assertEquals("m1", (lines.single() as ChatLine.Message).message.id)
        reducer.apply(powerUp("2", "CUSTOM", input = "go", at = "2026-11-25T10:00:02Z"), roomId = "100")
        assertEquals(1, lines.size)
        reducer.apply(powerUp("3", "CUSTOM", input = "other", at = "2026-11-25T10:00:03Z"), roomId = "100")
        assertEquals(2, lines.size)
    }

    @Test fun `points for a goal add up in one line`() {
        reducer.apply(powerUp("1", "GOAL", cost = 100, bits = null), roomId = "100")
        reducer.apply(powerUp("2", "GOAL", cost = 250, bits = null), roomId = "100")
        val line = lines.single() as ChatRedemptionLine
        assertEquals(350L, line.cost)
        assertEquals(1, line.count)
    }

    private fun notice(id: String, category: NoticeCategory, at: String, message: ChatMessage? = null, params: Map<String, String> = emptyMap()) =
        ChatEvent.Notice(id, category.name.lowercase(), "text $id", message, NoticeInfo(category, channelId = "100", userId = "g", timestamp = at, params = params))

    @Test fun `polls and the like can be left to their banners`() {
        reducer.hiddenGroups = setOf(NoticeCategory.Group.LIVE)
        reducer.apply(notice("p", NoticeCategory.POLL, "2026-11-25T10:00:00Z"))
        reducer.apply(notice("s", NoticeCategory.SUB, "2026-11-25T10:00:00Z"))
        assertEquals(listOf("n:s"), lines.map { it.key })
        reducer.hiddenGroups = emptySet()
        reducer.eventCards = false
        reducer.apply(notice("q", NoticeCategory.POLL, "2026-11-25T10:00:00Z", params = mapOf("detail" to "A · B")))
        assertEquals("text q (A · B)", (lines.last() as ChatLine.System).text)
    }

    private fun follow(id: String, name: String, at: String) = ChatEvent.Notice(
        id, "follow", "$name followed", null,
        NoticeInfo(NoticeCategory.FOLLOW, channelId = "100", userId = name, displayName = name, timestamp = at, params = mapOf(NoticeInfo.STACK to NoticeStacks.FOLLOW)),
    )

    @Test fun `follows in a row share one row`() {
        reducer.apply(follow("1", "Ann", "2026-11-25T10:00:00Z"))
        reducer.apply(ChatEvent.Message(msg("m")))
        reducer.apply(follow("2", "Bob", "2026-11-25T10:00:10Z"))
        reducer.apply(follow("3", "Cid", "2026-11-25T10:00:11Z"))
        reducer.apply(follow("4", "Dee", "2026-11-25T10:00:12Z"))
        assertEquals(listOf("Ann, Bob and 2 more followed"), lines.filterIsInstance<ChatEventLine>().map { it.text })
        // Much later: a row of its own.
        reducer.apply(follow("5", "Eve", "2026-11-25T11:00:00Z"))
        assertEquals("Eve followed", (lines.last() as ChatEventLine).text)
        reducer.hiddenGroups = setOf(NoticeCategory.Group.CHANNEL)
        reducer.apply(follow("6", "Fay", "2026-11-25T12:00:00Z"))
        assertEquals(3, lines.size)
    }

    @Test fun `timeouts say who and for how long, history only strikes through`() {
        reducer.apply(ChatEvent.Message(msg("a", user = "u1")))
        reducer.apply(ChatEvent.UserCleared("u1", "ann", seconds = 600), "100")
        reducer.apply(ChatEvent.UserCleared("u2", "bob", seconds = 600), "100")
        reducer.apply(ChatEvent.UserCleared("u3"), "100") // EventSub: no reason
        assertTrue(messages().single().deleted)
        assertEquals(listOf("ann and bob were timed out for 10 min"), lines.filterIsInstance<ChatEventLine>().map { it.text })
        reducer.apply(ChatEvent.Backfill(listOf(ChatEvent.UserCleared("u4", "cid", banned = true))), "100")
        assertEquals(2, lines.size)
    }

    @Test fun `a sub told twice is one card, with the viewer's words`() {
        fun sub(id: String, at: String, unshared: Boolean) = ChatEvent.Notice(
            id, "sub", id, null,
            NoticeInfo(NoticeCategory.SUB, channelId = "100", userId = "u1", displayName = "Ann", timestamp = at, params = if (unshared) mapOf(NoticeInfo.UNSHARED to "1") else emptyMap()),
        )
        reducer.apply(sub("eventsub", "2026-11-25T10:00:00Z", unshared = true))
        reducer.apply(ChatEvent.Message(msg("m")))
        reducer.apply(sub("shared", "2026-11-25T10:02:00Z", unshared = false))
        assertEquals(listOf("shared"), lines.filterIsInstance<ChatEventLine>().map { it.text })
        assertTrue(lines.last() is ChatEventLine)
        reducer.apply(sub("late", "2026-11-25T10:02:01Z", unshared = true))
        assertEquals(2, lines.size)
    }

    @Test fun `missed subs go where they belong in time`() {
        reducer.apply(ChatEvent.Message(msg("a", at = "2026-11-25T10:00:00Z")))
        reducer.apply(ChatEvent.Message(msg("z", at = "2026-11-25T10:01:00Z")))
        reducer.apply(
            ChatEvent.Backfill(
                listOf(
                    notice("s1", NoticeCategory.SUB, "2026-11-25T10:00:10Z"),
                    notice("s2", NoticeCategory.SUB, "2026-11-25T10:00:20Z"),
                    ChatEvent.Message(msg("b", at = "2026-11-25T10:00:30Z")),
                ),
            ),
        )
        assertEquals(listOf("m:a", "n:s1", "n:s2", "m:b", "m:z"), lines.map { it.key })
    }

    @Test fun `earlier subs show as cards among the earlier messages`() {
        val feed = ChatFeed(lines) { _, _ -> }
        val resub = msg("r1", text = "still here", at = "2026-11-25T10:00:10Z")
        val past = listOf(msg("a", at = "2026-11-25T10:00:00Z") to false, resub to true, msg("b", at = "2026-11-25T10:00:30Z") to false)
        val notices = listOf(
            notice("n1", NoticeCategory.RESUB, "2026-11-25T10:00:10Z", resub),
            notice("n2", NoticeCategory.COMMUNITY_GIFT, "2026-11-25T10:00:20Z", params = mapOf("total" to "2")),
            notice("n3", NoticeCategory.GIFT, "2026-11-25T10:00:21Z", params = mapOf("recipient" to "X")),
        )
        val block = feed.freshWithNotices(feed.pastLines(past) { it }, notices)
        assertEquals(listOf("m:a", "n:n1", "n:n2", "m:b"), block.map { it.key })
        assertTrue((block[1] as ChatEventLine).deleted)
        assertEquals(listOf("X"), (block[2] as ChatEventLine).recipients)
        lines += block
        // The same ones again: nothing new, not even the resub's message on its own.
        assertEquals(emptyList<ChatLine>(), feed.freshWithNotices(feed.pastLines(past) { it }, notices))

        // Without cards: the sentence, then the message.
        lines.clear()
        val plain = ChatFeed(lines) { _, _ -> }.also { it.reducer.eventCards = false }
        assertEquals(listOf("m:a", "n:n1", "m:r1", "n:n2", "n:n3", "m:b"), plain.freshWithNotices(plain.pastLines(past) { it }, notices).map { it.key })
    }

    @Test fun `connection status and backfill notes`() = EnglishTexts.use {
        val system = mutableListOf<String>()
        val feed = ChatFeed(lines) { text, _ -> system += text }.also { it.joinNotes = true }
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

    @Test fun `back after chat was let go in the background, it says so and that it is connected again`() = EnglishTexts.use {
        val system = mutableListOf<String>()
        val feed = ChatFeed(lines) { text, _ -> system += text }.also { it.joinNotes = true }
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

    @Test fun `opening a chat says nothing unless asked, a lost connection does`() = EnglishTexts.use {
        val system = mutableListOf<String>()
        val feed = ChatFeed(lines) { text, _ -> system += text }
        feed.show(ChatDisplayPrefs())
        feed.apply(ChatEvent.Connected)
        assertEquals(emptyList<String>(), system)
        feed.apply(ChatEvent.Reconnecting("Network lost"))
        feed.apply(ChatEvent.Connected)
        assertEquals(listOf("Chat disconnected (Network lost); reconnecting…", "Reconnected to chat"), system)

        // Each kind by its own switch; problems and what became of the user's own message always show.
        system.clear()
        feed.show(ChatDisplayPrefs(connectionNotes = false, roomNotes = false))
        feed.apply(ChatEvent.Reconnecting("Network lost"))
        feed.apply(ChatEvent.Connected)
        feed.apply(ChatEvent.Backfill(listOf(ChatEvent.Message(msg("x")))))
        feed.letGo()
        feed.apply(ChatEvent.Info("Slow mode", slowSeconds = 30))
        feed.apply(ChatEvent.ChatCleared)
        assertEquals(emptyList<String>(), system)
        feed.apply(ChatEvent.Info("Your message is held"))
        feed.apply(ChatEvent.Problem("Refused"))
        assertEquals(listOf("Your message is held", "Refused"), system)
    }

    @Test fun `without subs and raids, announcements and what was written with a sub stay`() {
        val feed = ChatFeed(lines) { _, _ -> }
        feed.show(ChatDisplayPrefs(chatNotices = false))
        val resub = msg("r1", text = "still here", at = "2026-11-25T10:00:10Z")
        feed.apply(notice("n1", NoticeCategory.RAID, "2026-11-25T10:00:00Z"))
        assertEquals(listOf("r1"), feed.apply(notice("n2", NoticeCategory.RESUB, "2026-11-25T10:00:10Z", resub)).map { it.id })
        feed.apply(notice("n3", NoticeCategory.ANNOUNCEMENT, "2026-11-25T10:00:20Z", msg("a1")))
        feed.apply(ChatEvent.Message(resub)) // the same message again: once
        assertEquals(listOf("m:r1", "n:n3"), lines.map { it.key })

        // Among the earlier messages too, each once (two lines with one key crash the list).
        lines.clear()
        val fresh = ChatFeed(lines) { _, _ -> }.also { it.show(ChatDisplayPrefs(chatNotices = false)) }
        val block = fresh.freshWithNotices(fresh.pastLines(listOf(resub to false)) { it }, listOf(notice("n2", NoticeCategory.RESUB, "2026-11-25T10:00:10Z", resub)))
        assertEquals(listOf("m:r1"), block.map { it.key })
    }

    @Test fun `focus leaves the messages, announcements and problems`() {
        val focused = ChatDisplayPrefs(joinNotes = true).focused()
        assertEquals(NoticeCategory.Group.entries.toSet(), focused.hiddenEventGroups)
        assertFalse(focused.joinNotes || focused.connectionNotes || focused.roomNotes || focused.redemptionLines)
    }

    @Test fun `how the stream plays is told when it changed`() {
        val adFree = StreamNote("Ad-free")
        val refused = StreamNote("Log in again", important = true)
        assertEquals(listOf(refused), notesToTell(listOf(adFree, refused), before = null, onJoin = false, focus = false))
        assertEquals(listOf(adFree), notesToTell(listOf(adFree), before = null, onJoin = true, focus = false))
        assertEquals(emptyList<StreamNote>(), notesToTell(listOf(adFree), before = setOf("Ad-free"), onJoin = false, focus = false))
        assertEquals(listOf(adFree), notesToTell(listOf(adFree), before = emptySet(), onJoin = false, focus = false))
        assertEquals(listOf(refused), notesToTell(listOf(adFree, refused), before = emptySet(), onJoin = true, focus = true))
    }
}
