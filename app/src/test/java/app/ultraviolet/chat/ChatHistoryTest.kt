package app.ultraviolet.chat

import app.ultraviolet.twitch.chat.ChatEvent
import app.ultraviolet.twitch.chat.ChatMessage
import app.ultraviolet.twitch.chat.Fragment
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Test

class ChatHistoryTest {
    private fun msg(id: String, user: String, at: String, fragments: List<Fragment> = listOf(Fragment.Text("hi"))) = ChatMessage(
        id = id, channelId = "c", userId = user, login = "u$user", displayName = "U$user", color = "#FF0000",
        badges = listOf(ChatMessage.Badge("subscriber", "6")), fragments = fragments,
        text = fragments.joinToString("") { it.text }, messageType = "text", bits = 0,
        reply = ChatMessage.Reply("p", "parent", "parent text"), sourceChannelId = null, timestamp = at,
    )

    @Test fun `phone and service messages are merged once each, in time order, with deletions`() {
        val local = listOf(msg("a", "1", "2026-11-25T10:00:00Z") to false, msg("b", "2", "2026-11-25T10:00:02Z") to false)
        val remote = listOf(
            ChatEvent.Message(msg("b", "2", "2026-11-25T10:00:02Z")),
            ChatEvent.Message(msg("c", "3", "2026-11-25T10:00:01Z")),
            ChatEvent.MessageDeleted("a"),
            ChatEvent.UserCleared("3"),
        )
        val merged = ChatHistory.merge(local, remote)
        assertEquals(listOf("a", "c", "b"), merged.map { it.first.id })
        assertEquals(listOf(true, true, false), merged.map { it.second })
    }

    @Test fun `a timeout leaves what was said after it`() {
        val timeout = ChatEvent.UserCleared("1", seconds = 60, atMillis = java.time.Instant.parse("2026-11-25T10:00:05Z").toEpochMilli())
        val local = listOf(msg("a", "1", "2026-11-25T10:00:00Z") to false, msg("b", "1", "2026-11-25T10:02:00Z") to false)
        assertEquals(listOf(true, false), ChatHistory.merge(local, listOf(timeout)).map { it.second })
    }

    @Test fun `notices come along from the time of the messages shown`() {
        fun notice(id: String, at: String) = ChatEvent.Notice(
            id, "sub", "text", null, app.ultraviolet.twitch.chat.NoticeInfo(app.ultraviolet.twitch.chat.NoticeCategory.SUB, timestamp = at),
        )
        val remote = listOf(notice("late", "2026-11-25T10:00:09Z"), notice("old", "2026-11-25T09:59:00Z"), notice("in", "2026-11-25T10:00:01Z"))
        val shown = listOf(msg("a", "1", "2026-11-25T10:00:00Z") to false)
        assertEquals(listOf("in", "late"), ChatHistory.notices(remote, shown).map { it.id })
        assertEquals(emptyList<ChatEvent.Notice>(), ChatHistory.notices(remote, emptyList()))
    }

    @Test fun `earlier notices end where the chat shown starts`() {
        fun notice(id: String, at: String) = ChatEvent.Notice(
            id, "sub", "text", null, app.ultraviolet.twitch.chat.NoticeInfo(app.ultraviolet.twitch.chat.NoticeCategory.SUB, timestamp = at),
        )
        val shown = listOf(msg("a", "1", "2026-11-25T10:00:00Z") to false)
        val before = java.time.Instant.parse("2026-11-25T10:00:05Z").toEpochMilli()
        val page = listOf(notice("in", "2026-11-25T10:00:01Z"), notice("shown already", "2026-11-25T10:00:05Z"))
        assertEquals(listOf("in"), ChatHistory.notices(page, shown, before).map { it.id })
    }

    @Test fun `a GIF is stored with its address`() {
        val original = msg("g", "1", "2026-11-25T10:00:00Z", listOf(Fragment.Text("look "), Fragment.Gif("[Yes]", "x", "https://g/x.gif?a=b"), Fragment.Text(" !")))
        val json = Json.encodeToString(StoredChat.serializer(), StoredChat.of(original))
        assertEquals(original, Json.decodeFromString(StoredChat.serializer(), json).toMessage())
    }

    @Test fun `a stored message comes back the same, minus third-party emotes which turn into text`() {
        val emote = app.ultraviolet.twitch.emotes.Emote(
            name = "Clap", id = "7tv1", provider = app.ultraviolet.twitch.emotes.EmoteProvider.SevenTv,
            animated = false, zeroWidth = false, width = 28, height = 28, urls = listOf("u"),
        )
        val original = msg(
            "x", "1", "2026-11-25T10:00:00Z",
            listOf(
                Fragment.Text("well "), Fragment.Emote("Kappa", "25", animated = true), Fragment.Text(" "),
                Fragment.ThirdPartyEmote("Clap", emote), Fragment.Text(" "), Fragment.Mention("@bob", "9", "bob"),
            ),
        )
        val json = Json.encodeToString(StoredChat.serializer(), StoredChat.of(original))
        val back = Json.decodeFromString(StoredChat.serializer(), json).toMessage()
        assertEquals(original.copy(fragments = back.fragments), back)
        assertEquals(
            listOf(Fragment.Text("well "), Fragment.Emote("Kappa", "25", true), Fragment.Text(" Clap "), Fragment.Mention("@bob", "9", "bob")),
            back.fragments,
        )
        assertEquals(original.text, back.text)
    }
}
