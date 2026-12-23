package app.ultraviolet.twitch

import app.ultraviolet.twitch.chat.ChatEvent
import app.ultraviolet.twitch.chat.Fragment
import app.ultraviolet.twitch.chat.IrcChatMapper
import app.ultraviolet.twitch.chat.IrcMessage
import app.ultraviolet.twitch.publicapi.ChannelStats
import app.ultraviolet.twitch.publicapi.TwitchPublic
import kotlinx.coroutines.test.runTest
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class GuestAccessTest {
    // ---- IRC ---------------------------------------------------------------------------------------------------

    @Test fun `a chat line with tags becomes a message`() {
        val line = "@badge-info=subscriber/14;badges=subscriber/12,premium/1;color=#1E90FF;display-name=Some\\sOne;" +
            "emotes=25:6-10/1902:27-31;id=abc-123;room-id=1001;tmi-sent-ts=1732400000000;user-id=42 " +
            ":someone!someone@someone.tmi.twitch.tv PRIVMSG #channel :hello Kappa @Streamer 😀 hi Keepo"
        val event = IrcChatMapper.toEvent(IrcMessage.parse(line)!!) as ChatEvent.Message
        val m = event.message
        assertEquals("abc-123", m.id)
        assertEquals("1001", m.channelId)
        assertEquals("42", m.userId)
        assertEquals("someone", m.login)
        assertEquals("Some One", m.displayName)
        assertEquals("#1E90FF", m.color)
        assertEquals(listOf("subscriber" to "12", "premium" to "1"), m.badges.map { it.setId to it.id })
        assertEquals("2024-11-23T22:13:20Z", m.timestamp)
        // Emote positions count code points: the emoji before Keepo is one, not two.
        val emotes = m.fragments.filterIsInstance<Fragment.Emote>()
        assertEquals(listOf("Kappa" to "25", "Keepo" to "1902"), emotes.map { it.text to it.id })
        val mention = m.fragments.filterIsInstance<Fragment.Mention>().single()
        assertEquals("streamer", mention.login)
        assertEquals(m.text, m.fragments.joinToString("") { it.text })
    }

    @Test fun `me messages, replies and highlights`() {
        val action = IrcMessage.parse(":a!a@a.tmi.twitch.tv PRIVMSG #c :\u0001ACTION waves\u0001")!!
        val m = IrcChatMapper.message(action)!!
        assertEquals("waves", m.text)
        assertTrue(m.action)

        val reply = IrcMessage.parse(
            "@reply-parent-msg-id=p1;reply-parent-user-login=bob;reply-parent-msg-body=hi\\sthere;msg-id=highlighted-message " +
                ":a!a@a.tmi.twitch.tv PRIVMSG #c :@bob yes",
        )!!
        val r = IrcChatMapper.message(reply)!!
        assertEquals("p1", r.reply!!.parentMessageId)
        assertEquals("hi there", r.reply!!.parentText)
        assertEquals("channel_points_highlighted", r.messageType)
    }

    @Test fun `moderation and notices`() {
        assertEquals(ChatEvent.MessageDeleted("m1"), IrcChatMapper.toEvent(IrcMessage.parse("@target-msg-id=m1 :tmi.twitch.tv CLEARMSG #c :bad")!!))
        assertEquals(ChatEvent.UserCleared("7", "troll", banned = true), IrcChatMapper.toEvent(IrcMessage.parse("@target-user-id=7 :tmi.twitch.tv CLEARCHAT #c :troll")!!))
        assertEquals(
            ChatEvent.UserCleared("7", "troll", seconds = 600),
            IrcChatMapper.toEvent(IrcMessage.parse("@ban-duration=600;target-user-id=7 :tmi.twitch.tv CLEARCHAT #c :troll")!!),
        )
        assertEquals(ChatEvent.ChatCleared, IrcChatMapper.toEvent(IrcMessage.parse(":tmi.twitch.tv CLEARCHAT #c")!!))
        assertEquals(ChatEvent.Connected, IrcChatMapper.toEvent(IrcMessage.parse("@room-id=1 :tmi.twitch.tv ROOMSTATE #c")!!))
        val sub = IrcChatMapper.toEvent(
            IrcMessage.parse("@id=n1;login=bob;msg-id=resub;system-msg=bob\\ssubscribed\\sfor\\s3\\smonths! :tmi.twitch.tv USERNOTICE #c :great stream")!!,
        ) as ChatEvent.Notice
        assertEquals("bob subscribed for 3 months!", sub.text)
        assertEquals("great stream", sub.userMessage!!.text)
        val raid = IrcChatMapper.toEvent(IrcMessage.parse("@id=n2;msg-id=raid;system-msg=5\\sraiders :tmi.twitch.tv USERNOTICE #c")!!) as ChatEvent.Notice
        assertNull(raid.userMessage)
        assertNull(IrcChatMapper.toEvent(IrcMessage.parse(":tmi.twitch.tv 001 justinfan1 :Welcome")!!))
    }

    @Test fun `a GIF is a picture with its title, its address untouched`() {
        val title = "[Y A Y Yes GIF by Djemilah Birnie]" // Twitch's example
        val url = "https://media4.giphy.com/media/joSNxeswxuc74Juo8X/giphy.gif?cid=a,1-2,b&ct=g"
        val m = (IrcChatMapper.toEvent(
            IrcMessage.parse("@id=g1;login=bob;room-id=1;gifs=0-33|joSNxeswxuc74Juo8X|$url :bob!bob@x PRIVMSG #c :$title")!!,
        ) as ChatEvent.Message).message
        assertEquals(listOf<Fragment>(Fragment.Gif(title, "joSNxeswxuc74Juo8X", url)), m.fragments)
        assertEquals(title, m.text)

        // Two of them, one after an emoji (one code point, two chars), with an emote whose word is also in a title.
        assertEquals(
            listOf(
                Fragment.Text("\uD83D\uDE00 "), Fragment.Gif("[a]", "1", "https://g/1.gif"), Fragment.Text(" "),
                Fragment.Emote("Kappa", "25", animated = true), Fragment.Text(" "), Fragment.Gif("[Kappa]", "2", "https://g/2.gif"),
            ),
            IrcChatMapper.fragments("\uD83D\uDE00 [a] Kappa [Kappa]", "25:6-10,13-17", "2-4|1|https://g/1.gif,12-18|2|https://g/2.gif"),
        )
    }

    @Test fun `a GIF without a usable address stays its title`() {
        assertEquals(listOf<Fragment>(Fragment.Text("[a]")), IrcChatMapper.fragments("[a]", "", "0-2|1|http://g/1.gif"))
        assertEquals(listOf<Fragment>(Fragment.Text("[a]")), IrcChatMapper.fragments("[a]", "", "0-9|1|https://g/1.gif"))
        assertEquals(listOf<Fragment>(Fragment.Text("[a]")), IrcChatMapper.fragments("[a]", "", "nonsense"))
    }

    @Test fun `malformed emote ranges are ignored`() {
        val f = IrcChatMapper.fragments("hi", "25:0-40")
        assertEquals(listOf<Fragment>(Fragment.Text("hi")), f)
    }

    // ---- GraphQL -----------------------------------------------------------------------------------------------

    private val server = MockWebServer()
    private lateinit var api: TwitchPublic

    @Before fun setUp() {
        server.start()
        api = TwitchPublic(OkHttpClient(), gqlUrl = server.url("/gql").toString(), clientId = "cid")
    }

    @After fun tearDown() = server.close()

    @Test fun `channels with and without a stream`() = runTest {
        server.enqueue(
            MockResponse.Builder().body(
                """{"data":{"users":[
                  {"id":"1","login":"live1","displayName":"Live1","profileImageURL":"https://img/1.png","broadcastSettings":{"title":"Hello"},
                   "stream":{"id":"s1","createdAt":"2026-11-24T08:00:00Z","viewersCount":1234,"previewImageURL":"https://prev/live_user_live1-440x248.jpg","game":{"id":"g","displayName":"Chess"}}},
                  {"id":"2","login":"off2","displayName":"Off2","profileImageURL":"","broadcastSettings":{"title":"old"},"stream":null},
                  null]}}""",
            ).build(),
        )
        val channels = api.channels(logins = listOf("Live1", "off2", "gone"))
        assertEquals(listOf("live1", "off2"), channels.map { it.user.login })
        val s = channels[0].stream!!
        assertEquals("Hello", s.title)
        assertEquals(1234, s.viewerCount)
        assertEquals("Chess", s.gameName)
        assertEquals("https://prev/live_user_live1-640x360.jpg", s.thumbnail(640, 360))
        assertNull(channels[1].stream)
        val request = server.takeRequest()
        assertEquals("cid", request.headers["Client-ID"])
        assertTrue(request.body!!.utf8().contains("\"logins\":[\"live1\",\"off2\",\"gone\"]"))
    }

    @Test fun `channel sizes and partner status`() = runTest {
        server.enqueue(
            MockResponse.Builder().body(
                """{"data":{"users":[
                  {"id":"1","followers":{"totalCount":19000000},"roles":{"isAffiliate":false,"isPartner":true}},
                  {"id":"2","followers":null,"roles":null},
                  null]}}""",
            ).build(),
        )
        assertEquals(
            mapOf("1" to ChannelStats(19_000_000, partner = true, affiliate = false), "2" to ChannelStats(null, partner = false, affiliate = false)),
            api.stats(listOf("1", "2", "3")),
        )
        assertTrue(server.takeRequest().body!!.utf8().contains("\"ids\":[\"1\",\"2\",\"3\"]"))
        assertEquals(emptyMap<String, ChannelStats>(), api.stats(emptyList()))
    }

    @Test fun `top streams and badges`() = runTest {
        server.enqueue(
            MockResponse.Builder().body(
                """{"data":{"streams":{"edges":[{"node":{"id":"s","viewersCount":5,"previewImageURL":"","createdAt":"",
                   "broadcaster":{"id":"9","login":"top","displayName":"Top","broadcastSettings":{"title":"T"}}}}]}}}""",
            ).build(),
        )
        val top = api.topStreams()
        assertEquals("top", top.single().userLogin)
        assertEquals("T", top.single().title)

        server.enqueue(
            MockResponse.Builder().body(
                """{"data":{"badges":[{"setID":"subscriber","version":"0","imageURL":"g0"},{"setID":"moderator","version":"1","imageURL":"m1"}],
                   "user":{"broadcastBadges":[{"setID":"subscriber","version":"0","imageURL":"c0"},{"setID":"subscriber","version":"12","imageURL":"c12"}]}}}""",
            ).build(),
        )
        val badges = api.badges("chan").associate { set -> set.setId to set.versions.associate { it.id to it.imageUrl2x } }
        assertEquals(mapOf("0" to "c0", "12" to "c12"), badges["subscriber"])
        assertEquals(mapOf("1" to "m1"), badges["moderator"])
    }
}
