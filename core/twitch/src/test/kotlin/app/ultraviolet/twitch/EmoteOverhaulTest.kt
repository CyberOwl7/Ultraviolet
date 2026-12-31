package app.ultraviolet.twitch

import app.ultraviolet.twitch.chat.ChatEvent
import app.ultraviolet.twitch.chat.ChatMessage
import app.ultraviolet.twitch.chat.Fragment
import app.ultraviolet.twitch.emotes.BttvEmotes
import app.ultraviolet.twitch.emotes.Emote
import app.ultraviolet.twitch.emotes.EmoteCatalog
import app.ultraviolet.twitch.emotes.EmoteIndex
import app.ultraviolet.twitch.emotes.EmoteProvider
import app.ultraviolet.twitch.emotes.EmoteRepository
import app.ultraviolet.twitch.emotes.EmoteSection
import app.ultraviolet.twitch.emotes.EmoteSet
import app.ultraviolet.twitch.emotes.EmoteSetStore
import app.ultraviolet.twitch.emotes.EmoteSource
import app.ultraviolet.twitch.emotes.EmoteHabits
import app.ultraviolet.twitch.emotes.EmoteUsage
import app.ultraviolet.twitch.emotes.FfzEmotes
import app.ultraviolet.twitch.emotes.GifLinks
import app.ultraviolet.twitch.emotes.RoomEmotes
import app.ultraviolet.twitch.emotes.SevenTvEmotes
import app.ultraviolet.twitch.emotes.StoredEmoteSet
import app.ultraviolet.twitch.emotes.emotesIn
import app.ultraviolet.twitch.emotes.getChannelEmotes
import app.ultraviolet.twitch.emotes.getUserEmotes
import app.ultraviolet.twitch.helix.HelixClient
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** The emote overhaul: all Twitch emote types, conditional re-checks, disk cache, per-room resolution, the catalog. */
class EmoteOverhaulTest {
    private val server = MockWebServer()
    private val http = OkHttpClient()

    @Before fun setUp() = server.start()

    @After fun tearDown() = server.close()

    private fun base(path: String) = server.url(path).toString().trimEnd('/')

    private fun emote(name: String, provider: EmoteProvider, owner: String? = null, type: String = "", id: String = "$provider-$name") =
        Emote(name, id, provider, animated = false, zeroWidth = false, width = 28, height = 28, urls = listOf("u/$id"), ownerId = owner, type = type)

    @Test
    fun `picker keys stay unique when a provider lists an emote twice`() {
        val a = emote("peepoHey", EmoteProvider.SevenTv, id = "01J3")
        val alias = emote("peepoHi", EmoteProvider.SevenTv, id = "01J3") // same 7TV emote under a second name
        val b = emote("Clap", EmoteProvider.SevenTv, id = "01K9")
        // Two copies of the channel's 7TV set (e.g. the stored one and a fresh one) plus an alias inside a set.
        val index = EmoteIndex(listOf(
            EmoteSet(EmoteProvider.SevenTv, channel = true, emotes = listOf(a, alias, b)),
            EmoteSet(EmoteProvider.SevenTv, channel = true, emotes = listOf(b, a)),
        ))
        val catalog = EmoteCatalog("c1", emptyList(), index)
        val sections = catalog.sections(EmoteUsage())
        assertEquals(sections.size, sections.map { it.id }.distinct().size)
        val keys = sections.flatMap { s -> s.emotes.map { s.id + "/" + it.key } }
        assertEquals(keys.size, keys.distinct().size)
        val found = catalog.search("peepo")
        assertEquals(found.size, found.map { it.key }.distinct().size)
    }

    // ---- Twitch ---------------------------------------------------------------------------------------------------

    @Test
    fun `every Twitch emote type is kept, over all pages, with owner and type`() = runTest {
        val types = listOf("globals", "smilies", "subscriptions", "bitstier", "follower", "hypetrain", "rewards", "limitedtime", "prime", "turbo", "channelpoints", "twofactor", "owl2019", "none")
        val pages = types.chunked(5).mapIndexed { i, chunk ->
            val data = chunk.joinToString(",") { t ->
                val owner = if (t in setOf("subscriptions", "bitstier", "follower", "channelpoints")) "77" else "0"
                """{"id":"id-$t","name":"e_$t","emote_type":"$t","emote_set_id":"s","owner_id":"$owner","format":["static","animated"],"scale":["1.0","2.0","3.0"],"theme_mode":["light","dark"]}"""
            }
            val cursor = if (i < 2) "\"c${i + 1}\"" else "null"
            """{"data":[$data],"template":"https://static-cdn.jtvnw.net/emoticons/v2/{{id}}/{{format}}/{{theme_mode}}/{{scale}}","pagination":{"cursor":$cursor}}"""
        }
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val page = when (request.url.queryParameter("after")) { "c1" -> 1; "c2" -> 2; else -> 0 }
                return MockResponse.Builder().body(pages[page]).build()
            }
        }
        val helix = HelixClient(http, "client", Fixtures.FakeTokens(), server.url("/helix").toString())

        val emotes = helix.getUserEmotes("me", broadcasterId = "77")
        assertEquals(types.size, emotes.size)
        assertEquals(types.toSet(), emotes.map { it.type }.toSet())
        // The channel's own come first.
        assertEquals(listOf("subscriptions", "bitstier", "follower", "channelpoints"), emotes.take(4).map { it.type })
        assertTrue(emotes.take(4).all { it.ownerId == "77" })
        assertNull(emotes.single { it.type == "globals" }.ownerId) // owner "0" = nobody's
        assertTrue(emotes.all { it.animated && it.url(1).contains("/default/dark/1.0") })
        assertEquals(3, server.requestCount)
    }

    @Test
    fun `the channel's own emotes with tiers`() = runTest {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest) = MockResponse.Builder().body(
                """{"data":[
                {"id":"a","name":"chanT1","images":{},"tier":"1000","emote_type":"subscriptions","emote_set_id":"1","format":["static"],"scale":["1.0"],"theme_mode":["dark"]},
                {"id":"b","name":"chanBits","images":{},"tier":"","emote_type":"bitstier","emote_set_id":"2","format":["static","animated"],"scale":["1.0"],"theme_mode":["dark"]},
                {"id":"c","name":"chanFollow","images":{},"tier":"","emote_type":"follower","emote_set_id":"3","format":["static"],"scale":["1.0"],"theme_mode":["dark"]}],
                "template":"https://static-cdn.jtvnw.net/emoticons/v2/{{id}}/{{format}}/{{theme_mode}}/{{scale}}"}""",
            ).build()
        }
        val helix = HelixClient(http, "client", Fixtures.FakeTokens(), server.url("/helix").toString())
        val emotes = helix.getChannelEmotes("77")
        assertEquals(listOf("1000", "", ""), emotes.map { it.tier })
        assertEquals(listOf("subscriptions", "bitstier", "follower"), emotes.map { it.type })
        assertTrue(emotes.all { it.ownerId == "77" })
        assertTrue(emotes[1].animated)
        val request = server.takeRequest().url
        assertEquals("/helix/chat/emotes", request.encodedPath)
        assertEquals("77", request.queryParameter("broadcaster_id"))
    }

    // ---- Third-party details and conditional requests ---------------------------------------------------------------

    @Test
    fun `creators come from each service`() = runTest {
        val bodies = mapOf(
            "/v3/users/twitch/1" to """{"emote_set":{"emotes":[{"id":"x","name":"GAMBA","flags":0,"data":{"animated":true,"flags":0,
                "owner":{"id":"o","display_name":"victorleporc_"},"host":{"url":"//cdn.7tv.app/emote/x","files":[{"name":"1x.webp","width":39,"height":32}]}}}]}}""",
            "/3/cached/users/twitch/1" to """{"channelEmotes":[{"id":"own","code":"chanOwn","imageType":"gif","userId":"u"}],
                "sharedEmotes":[{"id":"sh","code":"PepePls","imageType":"gif","animated":true,"user":{"id":"u2","name":"emjaykae","displayName":"EmJayKae","providerId":"1"}}]}""",
            "/v1/room/id/1" to """{"room":{},"sets":{"9":{"emoticons":[{"id":5,"name":"WideHard","width":50,"height":20,"urls":{"1":"https://cdn.frankerfacez.com/emote/5/1"},
                "owner":{"_id":1,"name":"fabulouspotato69","display_name":"FabulousPotato69"},"artist":null}]}}}""",
        )
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest) =
                bodies[request.url.encodedPath]?.let { MockResponse.Builder().body(it).build() } ?: MockResponse.Builder().code(404).build()
        }
        assertEquals("victorleporc_", SevenTvEmotes(http, base("/v3")).channel("1").single().creator)
        val bttv = BttvEmotes(http, base("/3")).channel("1")
        assertEquals(listOf(null, "EmJayKae"), bttv.map { it.creator })
        assertTrue(bttv[0].animated) // imageType gif, no "animated" field
        assertEquals("FabulousPotato69", FfzEmotes(http, base("/v1")).channel("1").single().creator)
    }

    @Test
    fun `BTTV and FFZ sets are re-checked with 304s, the emotes stay`() = runTest {
        var bttvCalls = 0
        var ffzCalls = 0
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when (request.url.encodedPath) {
                "/3/cached/users/twitch/5" -> {
                    bttvCalls++
                    if (request.headers["If-Modified-Since"] == "Wed, 25 Nov 2026 20:23:38 GMT") MockResponse.Builder().code(304).build()
                    else MockResponse.Builder().addHeader("Last-Modified", "Wed, 25 Nov 2026 20:23:38 GMT")
                        .body("""{"channelEmotes":[{"id":"b1","code":"bOne","imageType":"png"}],"sharedEmotes":[]}""").build()
                }
                "/v1/room/id/5" -> {
                    ffzCalls++
                    if (request.headers["If-None-Match"] == "W/\"abc\"") MockResponse.Builder().code(304).build()
                    else MockResponse.Builder().addHeader("ETag", "W/\"abc\"")
                        .body("""{"sets":{"1":{"emoticons":[{"id":7,"name":"fOne","urls":{"1":"https://cdn.frankerfacez.com/emote/7/1"}}]}}}""").build()
                }
                else -> MockResponse.Builder().code(404).build()
            }
        }
        var time = 0L
        val repo = EmoteRepository(listOf(BttvEmotes(http, base("/3")), FfzEmotes(http, base("/v1"))), now = { time })
        val enabled = setOf(EmoteProvider.Bttv, EmoteProvider.Ffz)
        val first = repo.index("5", enabled)
        assertTrue(first["bOne"] != null && first["fOne"] != null)

        time += 31 * 60_000L // stale: asked again, conditionally
        val second = repo.index("5", enabled)
        assertTrue(second["bOne"] != null && second["fOne"] != null)
        assertEquals(2, bttvCalls)
        assertEquals(2, ffzCalls)

        val check = repo.revalidate("5", enabled).filter { it.set.channel }
        assertTrue(check.none { it.changed || it.failed })
        assertEquals(listOf("bOne", "fOne"), check.flatMap { s -> s.set.emotes.map { it.name } })
    }

    @Test
    fun `sets come back from disk without network, and a re-check sees what changed`() = runTest {
        val disk = HashMap<String, StoredEmoteSet>()
        val store = object : EmoteSetStore {
            override suspend fun read(key: String) = disk[key]
            override suspend fun write(key: String, set: StoredEmoteSet) {
                disk[key] = set
            }
        }
        val source = ListSource(EmoteProvider.SevenTv)
        source.channel = listOf(emote("A", EmoteProvider.SevenTv))
        EmoteRepository(listOf(source), store = store).index("9", setOf(EmoteProvider.SevenTv))
        assertEquals(setOf("SevenTv:global", "SevenTv:9"), disk.keys)

        // A new launch: the cached index needs no fetch.
        val calls = source.calls
        val fresh = EmoteRepository(listOf(source), store = store)
        val cached = fresh.cachedIndex("9", setOf(EmoteProvider.SevenTv))
        assertTrue(cached!!["A"] != null)
        assertEquals(calls, source.calls)
        assertNull(fresh.cachedIndex("10", setOf(EmoteProvider.SevenTv)))

        assertFalse(fresh.revalidate("9", setOf(EmoteProvider.SevenTv)).single().changed)
        source.channel = listOf(emote("A", EmoteProvider.SevenTv), emote("B", EmoteProvider.SevenTv))
        val changed = fresh.revalidate("9", setOf(EmoteProvider.SevenTv)).single()
        assertTrue(changed.changed)
        assertEquals(listOf("A", "B"), disk.getValue("SevenTv:9").emotes.map { it.name })
    }

    // ---- Per-room resolution --------------------------------------------------------------------------------------

    private fun message(text: String, channel: String, source: String? = null) = ChatMessage(
        id = "m-$text-$channel", channelId = channel, userId = "u", login = "u", displayName = "u", color = "", badges = emptyList(),
        fragments = listOf(Fragment.Text(text)), text = text, messageType = "text", bits = 0, reply = null,
        sourceChannelId = source, timestamp = "",
    )

    private fun names(m: ChatMessage) = m.fragments.filterIsInstance<Fragment.ThirdPartyEmote>().map { "${it.emote.provider.label}:${it.text}" }

    @Test
    fun `a message uses the emotes of the channel it was sent in, never the watched one's`() = runTest {
        val source = ListSource(EmoteProvider.SevenTv)
        source.global = listOf(emote("EZ", EmoteProvider.SevenTv))
        source.channels["watched"] = listOf(emote("ONLYHERE", EmoteProvider.SevenTv))
        source.channels["other"] = listOf(emote("OTHERS", EmoteProvider.SevenTv))
        val scope = TestScope(StandardTestDispatcher(testScheduler))
        val rooms = RoomEmotes(EmoteRepository(listOf(source)), scope)
        rooms.load("watched")

        // Shared chat: sent in "other", shown in "watched". Not loaded yet: globals only, and a load starts.
        val shared = message("ONLYHERE OTHERS EZ", channel = "watched", source = "other")
        assertEquals(listOf("7TV:EZ"), names(rooms.resolve(shared)))
        assertNull(rooms.loadedIndex("other"))
        scope.advanceUntilIdle()
        assertNotNull(rooms.loadedIndex("other"))
        assertEquals(listOf("7TV:OTHERS", "7TV:EZ"), names(rooms.resolve(shared)))

        // The watched channel's own message.
        assertEquals(listOf("7TV:ONLYHERE", "7TV:EZ"), names(rooms.resolve(message("ONLYHERE OTHERS EZ", channel = "watched"))))
        // Through events, notices too.
        val event = rooms.resolve(ChatEvent.Message(shared)) as ChatEvent.Message
        assertEquals(listOf("7TV:OTHERS", "7TV:EZ"), names(event.message))
        assertSame(ChatEvent.ChatCleared, rooms.resolve(ChatEvent.ChatCleared))
    }

    @Test
    fun `a live change is still there when the channel opens again`() = runTest {
        val source = ListSource(EmoteProvider.SevenTv)
        val old = emote("OLD", EmoteProvider.SevenTv)
        source.channels["a"] = listOf(old)
        val repository = EmoteRepository(listOf(source))
        val rooms = RoomEmotes(repository, TestScope(StandardTestDispatcher(testScheduler)))
        rooms.load("a")
        assertTrue(rooms.applyLive("a", EmoteProvider.SevenTv, listOf(emote("NEW", EmoteProvider.SevenTv)), listOf(old.id)))
        val again = repository.cachedIndex("a", setOf(EmoteProvider.SevenTv))!!
        assertEquals(listOf("NEW"), again.sets.single { it.channel }.emotes.map { it.name })
        assertEquals(listOf("NEW"), repository.index("a", setOf(EmoteProvider.SevenTv)).sets.single { it.channel }.emotes.map { it.name })
    }

    @Test
    fun `turning a provider off drops loaded rooms`() = runTest {
        val source = ListSource(EmoteProvider.SevenTv)
        source.channels["a"] = listOf(emote("X", EmoteProvider.SevenTv))
        val scope = TestScope(StandardTestDispatcher(testScheduler))
        val rooms = RoomEmotes(EmoteRepository(listOf(source)), scope)
        rooms.load("a")
        assertTrue(rooms.index("a")["X"] != null)
        rooms.setEnabled(emptySet())
        assertNull(rooms.loadedIndex("a"))
        assertTrue(rooms.load("a").isEmpty)
    }

    // ---- Catalog ----------------------------------------------------------------------------------------------------

    private val twitch = listOf(
        emote("chanSub", EmoteProvider.Twitch, owner = "77", type = "subscriptions"),
        emote("chanFollow", EmoteProvider.Twitch, owner = "77", type = "follower"),
        emote("otherSub", EmoteProvider.Twitch, owner = "88", type = "subscriptions"),
        emote("otherFollow", EmoteProvider.Twitch, owner = "88", type = "follower"),
        emote("thirdBits", EmoteProvider.Twitch, owner = "99", type = "bitstier"),
        emote("Kappa", EmoteProvider.Twitch, type = "globals"),
        emote("PrimeYouDontSay", EmoteProvider.Twitch, type = "prime"),
    )
    private val index = EmoteIndex(
        listOf(
            EmoteSet(EmoteProvider.SevenTv, channel = true, listOf(emote("KEKW", EmoteProvider.SevenTv))),
            EmoteSet(EmoteProvider.Bttv, channel = false, listOf(emote("KEKW", EmoteProvider.Bttv), emote("FeelsGoodMan", EmoteProvider.Bttv))),
        ),
    )
    private val catalog = EmoteCatalog("77", twitch, index)

    @Test
    fun `only what can be used in this channel`() {
        val names = catalog.usable.map { it.name }
        assertTrue("chanFollow" in names) // this channel's follower emote
        assertFalse("otherFollow" in names) // another channel's: only usable there
        assertTrue("otherSub" in names && "thirdBits" in names && "Kappa" in names)
        assertEquals(EmoteProvider.SevenTv, catalog.usable.single { it.name == "KEKW" }.provider) // channel 7TV wins
        assertFalse(catalog.isUsable(emote("KEKW", EmoteProvider.Bttv)))
        assertFalse(catalog.isUsable(emote("OTHERS", EmoteProvider.SevenTv))) // another channel's 7TV emote
    }

    @Test
    fun `picker sections in order, favorites and usage only of usable emotes`() {
        val usage = EmoteUsage(
            favorites = listOf("Bttv:Bttv-FeelsGoodMan", "Twitch:Twitch-otherFollow"),
            recent = listOf("Twitch:Twitch-Kappa", "SevenTv:SevenTv-GONE"),
            counts = mapOf("Twitch:Twitch-thirdBits" to 5, "Twitch:Twitch-Kappa" to 1),
        )
        val sections = catalog.sections(usage)
        assertEquals(
            listOf("Favorites", "Recent", "MostUsed", "Channel", "ChannelThirdParty:SevenTv", "OtherChannel:99", "OtherChannel:88", "TwitchSpecial", "TwitchGlobal", "ThirdPartyGlobal:Bttv"),
            sections.map { it.id },
        )
        assertEquals(listOf("FeelsGoodMan"), sections[0].emotes.map { it.name })
        assertEquals(listOf("Kappa"), sections[1].emotes.map { it.name })
        assertEquals(listOf("thirdBits"), sections[2].emotes.map { it.name }) // used once isn't "most used"
        assertEquals(listOf("chanFollow", "chanSub"), sections[3].emotes.map { it.name })
        assertEquals(listOf("FeelsGoodMan"), sections.last().emotes.map { it.name }) // global KEKW is shadowed
        assertEquals(EmoteSection.Kind.OtherChannel, sections[5].kind)
    }

    @Test
    fun `search ranks prefix, case, favorites and use`() {
        val c = EmoteCatalog("1", listOf(emote("kekHeim", EmoteProvider.Twitch, owner = "1"), emote("xKEKx", EmoteProvider.Twitch, owner = "1")), index)
        assertEquals(listOf("KEKW", "kekHeim", "xKEKx"), c.search("KEK").map { it.name })
        val used = EmoteUsage(counts = mapOf("Twitch:Twitch-kekHeim" to 3))
        assertEquals(listOf("kekHeim", "KEKW", "xKEKx"), c.search("kek", EmoteHabits(used)).map { it.name })
        assertTrue(c.search("  ").isEmpty())
    }

    @Test
    fun `usage keeps recent order and counts, favorites toggle`() {
        var usage = EmoteUsage()
        usage = usage.used(listOf("a", "b", "a"))
        usage = usage.used(listOf("c"))
        assertEquals(listOf("c", "b", "a"), usage.recent)
        assertEquals(mapOf("a" to 1, "b" to 1, "c" to 1), usage.counts)
        usage = usage.used(listOf("a"))
        assertEquals(listOf("a", "c", "b"), usage.recent)
        assertEquals(2, usage.counts["a"])
        assertEquals(2, usage.used(listOf("x", "y", "z"), maxRecent = 2, maxCounted = 2).counts.size)
        usage = usage.toggleFavorite("b")
        assertTrue(usage.isFavorite("b"))
        assertFalse(usage.toggleFavorite("b").isFavorite("b"))
        assertEquals(listOf("Kappa", "KEKW"), emotesIn("Kappa hi KEKW Kappa? KEKW", catalog.usable).map { it.name }.distinct())
    }

    // ---- GIF links ---------------------------------------------------------------------------------------------------

    @Test
    fun `gif links`() {
        assertEquals("https://i.giphy.com/JIX9t2j0ZTN9S.gif", GifLinks.parse("https://giphy.com/gifs/funny-cat-JIX9t2j0ZTN9S")?.image)
        assertEquals("https://i.giphy.com/JIX9t2j0ZTN9S.gif", GifLinks.parse("https://giphy.com/gifs/JIX9t2j0ZTN9S")?.image)
        assertEquals("https://example.com/a/b.GIF?x=1", GifLinks.parse("https://example.com/a/b.GIF?x=1")?.image)
        assertTrue(GifLinks.parse("https://tenor.com/view/cat-gif-25088126")!!.needsLookup)
        assertTrue(GifLinks.parse("https://tenor.com/de/view/cat-gif-25088126")!!.needsLookup)
        assertNull(GifLinks.parse("http://example.com/a.gif")) // https only
        assertNull(GifLinks.parse("https://example.com/a.png"))
        assertNull(GifLinks.parse("https://twitch.tv/somebody"))
        assertEquals(listOf("https://example.com/x.gif"), GifLinks.find("look https://example.com/x.gif, wow").map { it.link })
        assertTrue(GifLinks.find("no links here").isEmpty())
    }

    @Test
    fun `tenor pages are looked up through oEmbed`() = runTest {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest) = MockResponse.Builder().body(
                """{"type":"video","thumbnail_url":"https://media.tenor.com/DKilhCWr0v4AAAAN/x.png","thumbnail_width":220}""",
            ).build()
        }
        val image = GifLinks.tenorImage(http, "https://tenor.com/view/cat-gif-25088126", server.url("/oembed"))
        assertEquals("https://media.tenor.com/DKilhCWr0v4AAAAN/x.png", image)
        assertEquals("https://tenor.com/view/cat-gif-25088126", server.takeRequest().url.queryParameter("url"))
    }

    /** A source serving fixed lists. */
    private class ListSource(override val provider: EmoteProvider) : EmoteSource {
        var global: List<Emote> = emptyList()
        var channel: List<Emote> = emptyList()
        val channels = HashMap<String, List<Emote>>()
        var calls = 0

        override suspend fun global(): List<Emote> = global.also { calls++ }

        override suspend fun channel(twitchUserId: String): List<Emote> = (channels[twitchUserId] ?: channel).also { calls++ }
    }
}
