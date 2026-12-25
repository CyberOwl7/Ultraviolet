package app.ultraviolet.twitch

import app.ultraviolet.twitch.spade.MinuteWatched
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.net.URLDecoder
import java.util.Base64

class MinuteWatchedTest {
    private val server = MockWebServer()
    private val watch = MinuteWatched.Watch("111", "222", "SomeOne", "333", "509658", "Just Chatting")

    @Before fun setUp() = server.start()
    @After fun tearDown() = server.close()

    private fun decode(form: String): String {
        val value = URLDecoder.decode(form.removePrefix("data="), "UTF-8")
        return String(Base64.getDecoder().decode(value), Charsets.UTF_8)
    }

    @Test
    fun `the payload is the web player's minute-watched event`() {
        val event = TwitchJson.parseToJsonElement(String(Base64.getDecoder().decode(MinuteWatched.payload(watch)))).jsonArray.single().jsonObject
        assertEquals("minute-watched", event["event"]!!.jsonPrimitive.content)
        val p = event["properties"]!!.jsonObject
        assertEquals("222", p["channel_id"]!!.jsonPrimitive.content)
        assertEquals("333", p["broadcast_id"]!!.jsonPrimitive.content)
        assertEquals("111", p["user_id"]!!.jsonPrimitive.content)
        assertEquals("someone", p["channel"]!!.jsonPrimitive.content)
        assertEquals("site", p["player"]!!.jsonPrimitive.content)
        assertTrue(p["live"]!!.jsonPrimitive.boolean)
        assertEquals("509658", p["game_id"]!!.jsonPrimitive.content)
        val noGame = MinuteWatched.payload(watch.copy(gameId = "", gameName = null))
        assertTrue("game" !in String(Base64.getDecoder().decode(noGame)))
    }

    @Test
    fun `a past broadcast and a clip are reported as the web player does`() {
        fun event(replay: MinuteWatched.Replay, moment: MinuteWatched.Moment, position: Long, played: Int) =
            TwitchJson.parseToJsonElement(String(Base64.getDecoder().decode(MinuteWatched.payload(replay, moment, position, played)))).jsonArray.single().jsonObject
        val vod = MinuteWatched.Replay("111", "222", "SomeOne", "2968786694", clipSlug = null, sessionId = "abc")
        val minute = event(vod, MinuteWatched.Moment.Minute, position = 75, played = 75)
        assertEquals("minute-watched", minute["event"]!!.jsonPrimitive.content)
        assertEquals(
            """{"channel_id":"222","player":"site","user_id":"111","live":false,"channel":"someone","location":"vod","content_mode":"vod",""" +
                """"vod_type":"archive","vod_id":"2968786694","vod_timestamp":75,"minutes_logged":1,"play_session_id":"abc","logged_in":true}""",
            minute["properties"].toString(),
        )
        assertEquals("video-play", event(vod, MinuteWatched.Moment.Start, 0, 0)["event"]!!.jsonPrimitive.content)

        val clip = vod.copy(videoId = "435899072", clipSlug = "SomeSlug")
        val clipMinute = event(clip, MinuteWatched.Moment.Minute, position = 9, played = 9)
        assertEquals("clips_minute_watched", clipMinute["event"]!!.jsonPrimitive.content)
        val p = clipMinute["properties"]!!.jsonObject
        assertEquals("clip", p["content_mode"]!!.jsonPrimitive.content)
        assertEquals("clip", p["vod_type"]!!.jsonPrimitive.content)
        assertEquals("435899072", p["vod_id"]!!.jsonPrimitive.content)
        assertEquals("SomeSlug", p["clip_slug"]!!.jsonPrimitive.content)
        val seconds = event(clip, MinuteWatched.Moment.Seconds, position = 5, played = 5)
        assertEquals("n_second_play", seconds["event"]!!.jsonPrimitive.content)
        assertEquals("5", seconds["properties"]!!.jsonObject["seconds_after_play"]!!.jsonPrimitive.content)
    }

    @Test
    fun `finds the spade address in the page or its settings script`() {
        assertEquals("https://video-edge-abc.example/v1/segment/x", MinuteWatched.spadeUrlIn("""{"spade_url":"https:\/\/video-edge-abc.example\/v1\/segment\/x"}"""))
        assertEquals("https://spade.example/track", MinuteWatched.spadeUrlIn("""a={spadeUrl:"x","spadeUrl":"https://spade.example/track"}"""))
        assertNull(MinuteWatched.spadeUrlIn("nothing here"))
        assertEquals(
            "https://static.twitchcdn.net/config/settings.0123abcd.js",
            MinuteWatched.settingsScriptIn("""<script src="https://static.twitchcdn.net/config/settings.0123abcd.js" crossorigin>"""),
        )
    }

    @Test
    fun `looks the address up once, sends the event, and looks again after a refusal`() = runTest {
        val spade = server.url("/spade").toString()
        // The address straight in the page (the settings-script pattern needs Twitch's hosts).
        server.enqueue(MockResponse.Builder().body("""<script>"spade_url":"$spade"</script>""").build())
        server.enqueue(MockResponse.Builder().code(204).build())
        server.enqueue(MockResponse.Builder().code(204).build())
        server.enqueue(MockResponse.Builder().code(400).build())
        val reporter = MinuteWatched(OkHttpClient(), siteUrl = server.url("/").toString().trimEnd('/'))

        assertEquals(MinuteWatched.Result.Sent(204), reporter.send(watch))
        assertEquals("/someone", server.takeRequest().target)
        val post = server.takeRequest()
        assertEquals("/spade", post.target)
        assertTrue(post.headers["User-Agent"]!!.contains("Chrome"))
        assertTrue(decode(post.body!!.utf8()).contains("\"broadcast_id\":\"333\""))
        assertEquals(MinuteWatched.Result.Sent(204), reporter.send(watch))
        assertEquals("/spade", server.takeRequest().target) // the address was kept
        assertEquals(MinuteWatched.Result.Refused(400), reporter.send(watch))
        server.takeRequest()
        server.enqueue(MockResponse.Builder().body("no address").build())
        assertTrue(reporter.send(watch) is MinuteWatched.Result.Failed)
        assertEquals("/someone", server.takeRequest().target) // looked up again
    }

    @Test
    fun `an unreachable spade host is named, so the app can tell a DNS block`() = runTest {
        val closed = java.net.ServerSocket(0).use { it.localPort }
        server.enqueue(MockResponse.Builder().body(""""spade_url":"http://127.0.0.1:$closed/track"""").build())
        val result = MinuteWatched(OkHttpClient(), siteUrl = server.url("/").toString().trimEnd('/')).send(watch)
        assertEquals("127.0.0.1", (result as MinuteWatched.Result.Failed).host)
    }

    @Test
    fun `asking whether reports get through reports nothing`() = runTest {
        val spade = server.url("/track").toString()
        server.enqueue(MockResponse.Builder().body("""{"spade_url":"$spade"}""").build())
        server.enqueue(MockResponse.Builder().code(405).build())
        val result = MinuteWatched(OkHttpClient(), server.url("/").toString().trimEnd('/')).reachable("someone")
        assertEquals(MinuteWatched.Result.Refused(405), result)
        server.takeRequest()
        val asked = server.takeRequest()
        assertEquals("GET", asked.method)
        assertEquals(0L, asked.bodySize)
    }
}
