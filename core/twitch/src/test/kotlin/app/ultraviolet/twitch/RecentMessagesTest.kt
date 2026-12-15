package app.ultraviolet.twitch

import app.ultraviolet.twitch.chat.ChatEvent
import app.ultraviolet.twitch.chat.Fragment
import app.ultraviolet.twitch.chat.RecentMessages
import kotlinx.coroutines.test.runTest
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RecentMessagesTest {
    private val server = MockWebServer().apply { start() }

    @After fun tearDown() = server.close()

    private val privmsg = "@badge-info=;badges=subscriber/6;color=#1E90FF;display-name=00Bluey;emotes=22639:0-7;" +
        "id=4dd274c9;room-id=71092938;tmi-sent-ts=1795568875564;user-id=111247846;historical=1;" +
        "rm-received-ts=1795568875732 :00bluey!00bluey@00bluey.tmi.twitch.tv PRIVMSG #xqc :BabyRage hi @someone"

    @Test fun `parses the service's IRC lines into chat events`() {
        val events = RecentMessages.parse(
            listOf(
                privmsg,
                "@room-id=1;tmi-sent-ts=1 :tmi.twitch.tv ROOMSTATE #xqc", // not history
                "@target-msg-id=abc;room-id=1;tmi-sent-ts=2 :tmi.twitch.tv CLEARMSG #xqc :bad",
                privmsg.replace("id=4dd274c9", "id=gone").replace(";historical=1", ";historical=1;rm-deleted=1"),
            ),
        )
        assertEquals(4, events.size)
        val m = (events[0] as ChatEvent.Message).message
        assertEquals("00Bluey", m.displayName)
        assertEquals("71092938", m.channelId)
        assertTrue(m.fragments.first() is Fragment.Emote)
        assertTrue(m.fragments.any { it is Fragment.Mention })
        assertEquals(java.time.Instant.ofEpochMilli(1795568875564).toString(), m.timestamp)
        assertEquals(ChatEvent.MessageDeleted("abc"), events[1])
        assertEquals(ChatEvent.MessageDeleted("gone"), events[3])
    }

    @Test fun `first-time and returning chatter flags come from the IRC tags`() {
        val first = (RecentMessages.parse(listOf(privmsg.replace("id=4dd274c9;", "first-msg=1;id=4dd274c9;")))[0] as ChatEvent.Message).message
        val back = (RecentMessages.parse(listOf(privmsg.replace("id=4dd274c9;", "id=4dd274c9;returning-chatter=1;")))[0] as ChatEvent.Message).message
        assertEquals(true, first.isFirstTimeChat)
        assertEquals(false, first.returningChatter)
        assertEquals(true, back.returningChatter)
        assertEquals(false, back.isFirstTimeChat)
    }

    @Test fun `asks the service for the channel and a limit`() = runTest {
        val body = """{"messages":["${privmsg.replace("\"", "\\\"")}"],"error":null,"error_code":null}"""
        server.enqueue(MockResponse.Builder().body(body).build())
        val client = RecentMessages(OkHttpClient(), server.url("/api/v2/recent-messages/").toString())
        val events = client.fetch("XQC", limit = 50)
        assertEquals(1, events.size)
        val request = server.takeRequest()
        assertEquals("/api/v2/recent-messages/xqc", request.url.encodedPath)
        assertEquals("50", request.url.queryParameter("limit"))
    }
}
