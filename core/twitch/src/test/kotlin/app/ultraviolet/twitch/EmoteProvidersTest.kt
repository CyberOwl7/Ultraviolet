package app.ultraviolet.twitch

import app.ultraviolet.twitch.emotes.BttvEmotes
import app.ultraviolet.twitch.emotes.EmoteApiException
import app.ultraviolet.twitch.emotes.EmoteProvider
import app.ultraviolet.twitch.emotes.FfzEmotes
import app.ultraviolet.twitch.emotes.SevenTvEmotes
import app.ultraviolet.twitch.emotes.getUserEmotes
import app.ultraviolet.twitch.helix.HelixClient
import kotlinx.coroutines.test.runTest
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test

/** Parsing of trimmed real responses (fetched 2026-11-23) from 7TV, BTTV and FFZ, served by a local server. */
class EmoteProvidersTest {
    private val server = MockWebServer()
    private val http = OkHttpClient()
    /** Path -> (status, fixture file). */
    private val routes = HashMap<String, Pair<Int, String>>()

    @Before fun setUp() {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val (code, file) = routes[request.url.encodedPath] ?: return MockResponse.Builder().code(500).build()
                return MockResponse.Builder().code(code).body(fixture(file)).build()
            }
        }
        server.start()
    }

    @After fun tearDown() = server.close()

    private fun base(path: String) = server.url(path).toString().trimEnd('/')

    @Test
    fun `7TV global set with zero-width flags and sizes`() = runTest {
        routes["/v3/emote-sets/global"] = 200 to "7tv_global.json"
        val emotes = SevenTvEmotes(http, base("/v3")).global().associateBy { it.name }

        assertEquals(setOf("RainTime", "Clap", "EZ"), emotes.keys)
        val rain = emotes.getValue("RainTime")
        assertTrue(rain.zeroWidth)
        assertTrue(rain.animated)
        assertEquals(EmoteProvider.SevenTv, rain.provider)
        assertEquals("https://cdn.7tv.app/emote/01FCY771D800007PQ2DF3GDTN6/2x.webp", rain.url(2))
        assertEquals("https://cdn.7tv.app/emote/01FCY771D800007PQ2DF3GDTN6/3x.webp", rain.url(3))
        assertEquals("https://cdn.7tv.app/emote/01FCY771D800007PQ2DF3GDTN6/1x.gif", rain.url(1, gif = true))

        val clap = emotes.getValue("Clap")
        assertFalse(clap.zeroWidth)
        assertEquals(22, clap.width)
        assertEquals(32, clap.height)

        val ez = emotes.getValue("EZ")
        assertFalse(ez.animated)
        assertEquals(ez.url(2), ez.url(2, gif = true)) // static: no GIF version needed
    }

    @Test
    fun `7TV channel set keeps wide emotes wide`() = runTest {
        routes["/v3/users/twitch/71092938"] = 200 to "7tv_user.json"
        val emotes = SevenTvEmotes(http, base("/v3")).channel("71092938").associateBy { it.name }

        assertEquals(setOf("wideVIBE", "OMEGALUL"), emotes.keys)
        assertEquals(3f, emotes.getValue("wideVIBE").aspectRatio)
        assertEquals(1f, emotes.getValue("OMEGALUL").aspectRatio)
    }

    @Test
    fun `BTTV global leaves out modifiers and marks overlay emotes zero-width`() = runTest {
        routes["/3/cached/emotes/global"] = 200 to "bttv_global.json"
        val emotes = BttvEmotes(http, base("/3")).global().associateBy { it.name }

        assertEquals(setOf("bttvNice", "FeelsGoodMan", "SourPls", "cvMask"), emotes.keys) // "c!" is a modifier
        assertTrue(emotes.getValue("cvMask").zeroWidth)
        assertFalse(emotes.getValue("bttvNice").zeroWidth)
        assertEquals(42, emotes.getValue("bttvNice").width)
        assertEquals(28, emotes.getValue("FeelsGoodMan").width) // no size sent = 28x28

        val sourPls = emotes.getValue("SourPls")
        assertTrue(sourPls.animated)
        assertEquals("https://cdn.betterttv.net/emote/566ca38765dbbdab32ec0560/2x.webp", sourPls.url(2))
        assertEquals("https://cdn.betterttv.net/emote/566ca38765dbbdab32ec0560/2x", sourPls.url(2, gif = true))
        assertEquals("https://cdn.betterttv.net/emote/566c9fde65dbbdab32ec053e/3x", emotes.getValue("FeelsGoodMan").url(3))
    }

    @Test
    fun `BTTV channel has its own and shared emotes`() = runTest {
        routes["/3/cached/users/twitch/22484632"] = 200 to "bttv_user.json"
        val emotes = BttvEmotes(http, base("/3")).channel("22484632")

        assertEquals(listOf("forsenBlunder", "forsenCoomer", "eShrug", "RebeccaBlack", "EZ"), emotes.map { it.name })
        assertEquals(77f / 28f, emotes.single { it.name == "eShrug" }.aspectRatio)
    }

    @Test
    fun `FFZ global only has the default sets, without modifiers`() = runTest {
        routes["/v1/set/global"] = 200 to "ffz_global.json"
        val emotes = FfzEmotes(http, base("/v1")).global()

        // Set 1532818 (ffzHyper) is for listed users only; ffzW in a default set is a modifier.
        assertEquals(listOf("ZrehplaR", "CatBag", "LilZ"), emotes.map { it.name })
        val lilZ = emotes.last()
        assertEquals("28136", lilZ.id)
        assertEquals("https://cdn.frankerfacez.com/emote/28136/4", lilZ.url(3))
        assertEquals(32f / 23f, lilZ.aspectRatio)
    }

    @Test
    fun `FFZ room with a wide and an animated emote`() = runTest {
        routes["/v1/room/id/71092938"] = 200 to "ffz_room.json"
        val emotes = FfzEmotes(http, base("/v1")).channel("71092938").associateBy { it.name }

        assertEquals(2.5f, emotes.getValue("WideHard").aspectRatio)
        assertFalse(emotes.getValue("WideHard").animated)
        val fall = emotes.getValue("fallDamage")
        assertTrue(fall.animated)
        assertEquals("https://cdn.frankerfacez.com/emote/739826/animated/2", fall.url(2))
        assertEquals("https://cdn.frankerfacez.com/emote/739826/animated/4.gif", fall.url(3, gif = true))
    }

    @Test
    fun `a channel without an account on a service has no emotes there`() = runTest {
        routes["/v3/users/twitch/1"] = 404 to "7tv_404.json"
        routes["/3/cached/users/twitch/1"] = 404 to "bttv_404.json"
        routes["/v1/room/id/1"] = 404 to "ffz_404.json"

        assertEquals(emptyList<Any>(), SevenTvEmotes(http, base("/v3")).channel("1"))
        assertEquals(emptyList<Any>(), BttvEmotes(http, base("/3")).channel("1"))
        assertEquals(emptyList<Any>(), FfzEmotes(http, base("/v1")).channel("1"))
    }

    @Test
    fun `other errors are reported`() = runTest {
        try {
            SevenTvEmotes(http, base("/v3")).global() // no route: 500
            fail("expected an exception")
        } catch (e: EmoteApiException) {
            assertEquals(500, e.status)
            assertEquals(EmoteProvider.SevenTv, e.provider)
        }
    }

    @Test
    fun `the user's Twitch emotes, all pages, the channel's first`() = runTest {
        val page1 = """{"data":[
            {"id":"25","name":"Kappa","emote_type":"globals","emote_set_id":"0","owner_id":"0","format":["static"],"scale":["1.0"],"theme_mode":["dark"]},
            {"id":"e1","name":"chanHi","emote_type":"subscriptions","owner_id":"77","format":["static","animated"]}],
            "template":"https://static-cdn.jtvnw.net/emoticons/v2/{{id}}/{{format}}/{{theme_mode}}/{{scale}}",
            "pagination":{"cursor":"next"}}"""
        val page2 = """{"data":[{"id":"25","name":"Kappa","owner_id":"0","format":["static"]},{"id":"e2","name":"otherWave","owner_id":"9","format":["static"]}],
            "template":"https://static-cdn.jtvnw.net/emoticons/v2/{{id}}/{{format}}/{{theme_mode}}/{{scale}}","pagination":{}}"""
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse =
                MockResponse.Builder().body(if (request.url.queryParameter("after") == "next") page2 else page1).build()
        }
        val helix = HelixClient(http, "client", Fixtures.FakeTokens(), server.url("/helix").toString())

        val emotes = helix.getUserEmotes("me", broadcasterId = "77")
        assertEquals(listOf("chanHi", "Kappa", "otherWave"), emotes.map { it.name })
        assertEquals("https://static-cdn.jtvnw.net/emoticons/v2/e1/default/dark/3.0", emotes[0].url(3)) // as chat loads it
        assertTrue(emotes[0].animated)
        assertEquals(EmoteProvider.Twitch, emotes[1].provider)
        val first = server.takeRequest().url
        assertEquals("/helix/chat/emotes/user", first.encodedPath)
        assertEquals("me", first.queryParameter("user_id"))
        assertEquals("77", first.queryParameter("broadcaster_id"))
    }

    private fun fixture(name: String): String =
        javaClass.getResourceAsStream("/emotes/$name")?.use { it.readBytes().decodeToString() } ?: error("No fixture $name")
}
