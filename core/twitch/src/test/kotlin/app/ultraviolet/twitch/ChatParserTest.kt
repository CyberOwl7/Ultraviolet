package app.ultraviolet.twitch

import app.ultraviolet.twitch.chat.ChatEvent
import app.ultraviolet.twitch.chat.ChatParser
import app.ultraviolet.twitch.chat.Fragment
import app.ultraviolet.twitch.chat.IrcChatMapper
import app.ultraviolet.twitch.chat.IrcMessage
import app.ultraviolet.twitch.eventsub.EventSubMessage
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatParserTest {
    @Test fun `a message's send time is read from its timestamp, or null without one`() {
        val m = IrcChatMapper.message(IrcMessage.parse("@id=1;tmi-sent-ts=1700000000123 :x!x@x.tmi.twitch.tv PRIVMSG #a :hi")!!)!!
        assertEquals(1700000000123L, m.timestampMillis)
        assertNull(m.copy(timestamp = "").timestampMillis)
    }

    @Test fun `a me message from EventSub loses its ACTION wrapper`() {
        fun event(text: String) = kotlinx.serialization.json.Json.parseToJsonElement(
            """{"message_id":"1","message":{"text":"$text","fragments":[{"type":"text","text":"waves"}]}}""",
        ).jsonObject
        val me = ChatParser.message(event("\\u0001ACTION waves\\u0001"), "")
        assertTrue(me.action)
        assertEquals("waves", me.text)
        assertEquals("waves", me.fragments.single().text)
        assertTrue(!ChatParser.message(event("waves"), "").action)
    }

    @Test
    fun `parses a chat message with emote and mention fragments`() {
        val n = EventSubMessage.parse(Fixtures.chatMessageFrame()) as EventSubMessage.Notification
        assertEquals("channel.chat.message", n.subscriptionType)
        assertEquals("1971641", n.condition["broadcaster_user_id"])

        val event = ChatParser.parse(n.subscriptionType, n.event, n.timestamp) as ChatEvent.Message
        val m = event.message
        assertEquals("cc106a89", m.id)
        assertEquals("Viewer32", m.displayName)
        assertEquals("#00FF7F", m.color)
        assertEquals(listOf("moderator"), m.badges.map { it.setId })
        assertEquals(4, m.fragments.size)
        val emote = m.fragments[1] as Fragment.Emote
        assertEquals("25", emote.id)
        assertEquals("https://static-cdn.jtvnw.net/emoticons/v2/25/static/dark/2.0", emote.url())
        assertTrue(m.fragments[3] is Fragment.Mention)
        assertEquals(null, m.sourceChannelId)
    }

    @Test
    fun `parses deletes and clears`() {
        val json = app.ultraviolet.twitch.TwitchJson.parseToJsonElement(
            """{"message_id":"abc","target_user_id":"42"}""",
        ) as kotlinx.serialization.json.JsonObject
        assertEquals(ChatEvent.MessageDeleted("abc"), ChatParser.parse("channel.chat.message_delete", json, ""))
        assertEquals(ChatEvent.UserCleared("42"), ChatParser.parse("channel.chat.clear_user_messages", json, ""))
        assertEquals(ChatEvent.ChatCleared, ChatParser.parse("channel.chat.clear", json, ""))
    }

    @Test
    fun `parses welcome, keepalive and reconnect frames`() {
        assertEquals(EventSubMessage.Welcome("s-9", 30), EventSubMessage.parse(Fixtures.welcome("s-9", 30)))
        assertEquals(EventSubMessage.Keepalive, EventSubMessage.parse(Fixtures.keepalive()))
        val reconnect = """{"metadata":{"message_type":"session_reconnect"},"payload":{"session":{"id":"s","reconnect_url":"wss://x/ws?id=1"}}}"""
        assertEquals(EventSubMessage.Reconnect("wss://x/ws?id=1"), EventSubMessage.parse(reconnect))
    }
}
