package app.ultraviolet.twitch

import app.ultraviolet.twitch.check.NotSentException
import app.ultraviolet.twitch.events.EventBar
import app.ultraviolet.twitch.events.EventBarGql
import app.ultraviolet.twitch.events.EventBook
import app.ultraviolet.twitch.events.LocalText
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.time.Instant

class EventBookTest {
    private fun ms(iso: String) = Instant.parse(iso).toEpochMilli()

    /** The file phones fetch: every entry in it must be one the app takes. */
    @Test fun `the published book is read whole`() {
        val file = File("../../events/events.json")
        assertTrue(file.length() < EventBook.MAX_BYTES)
        val root = TwitchJson.parseToJsonElement(file.readText()).jsonObject
        val book = EventBook.parse(file.readText())
        assertEquals((root["giftEvents"] as JsonArray).size, book.giftEvents.size)
        assertEquals((root["bars"] as JsonArray).size, book.bars.size)
        assertEquals(book.bars.size, book.bars.map { it.id }.toSet().size)
        for (e in book.giftEvents) {
            assertNotNull("${e.id}: from", e.window.from)
            assertTrue("${e.id}: dates", e.window.from!! < e.window.until!!)
        }
        // Whoever writes a colour or picture wants it shown.
        fun styles(o: JsonObject): List<JsonObject> = o.entries.flatMap { (k, v) ->
            when (v) {
                is JsonObject -> if (k == "style") listOf(v) else styles(v)
                is JsonArray -> v.filterIsInstance<JsonObject>().flatMap(::styles)
                else -> emptyList()
            }
        }
        styles(root).forEach { s ->
            s.forEach { (k, v) ->
                val text = (v as JsonPrimitive).content
                assertTrue("$k: $text", if (k == "image") text.startsWith("https://") else Regex("#[0-9A-Fa-f]{6}").matches(text))
            }
        }
    }

    @Test fun `the gift sub event changes its look with time`() {
        val e = EventBook.parse(File("../../events/events.json").readText()).giftEvent(ms("2026-12-26T12:00:00Z"))!!
        val now = ms("2026-12-26T12:00:00Z")
        assertEquals("Bonus Round", e.name.get(listOf("de")))
        assertTrue(e.styleAt(now, partnerShown = false).imageUrl!!.endsWith("chest-purple.png"))
        assertTrue(e.styleAt(now, partnerShown = true).imageUrl!!.endsWith("rivals-badge.jpg"))
        assertEquals("#1E69FF", e.styleAt(now, partnerShown = true).background)
        assertEquals("Marvel Rivals", e.partnerAt(now, true)!!.get(emptyList()))
        assertNull(e.partnerAt(now, false))
        assertNull(e.partnerAt(ms("2026-12-29T00:00:00Z"), true))
        val end = ms("2026-12-31T00:00:00Z")
        assertEquals("#F7262C", e.styleAt(end, true).background)
        assertEquals("#FBDB2B", e.styleAt(end, true).accent)
        assertTrue(e.aboutAt(end).get(listOf("en-US")).startsWith("Last hours"))
        assertNull(EventBook.parse(File("../../events/events.json").readText()).giftEvent(ms("2027-01-02T00:00:00Z")))
    }

    @Test fun `texts come in the user's language`() {
        val t = LocalText.of(TwitchJson.parseToJsonElement("""{"en":"Hi","pt-BR":"Oi","zh-Hant":"嗨","de":"Hallo"}"""))
        assertEquals("Hallo", t.get(listOf("de-AT")))
        assertEquals("Oi", t.get(listOf("pt-BR")))
        assertEquals("嗨", t.get(listOf("zh-Hant-TW")))
        assertEquals("Hi", t.get(listOf("fr-FR")))
        assertEquals("Hallo", t.get(listOf("fr", "de")))
    }

    private val example = """
        {"off":["clips","sponsors"],"bars":[
          {"id":"train","title":"Level {level}","text":"{left} more to Level {next}","where":{"categories":["7"]},
           "source":{"query":"query(${'$'}id: ID!) { channel(id: ${'$'}id) { train { progress { level { value } goal now } rates { value } } } }",
             "values":{"next":"channel.train.progress.level.value","level":{"of":"next","add":-1},"goal":"channel.train.progress.goal",
               "now":"channel.train.progress.now","worth":"channel.train.rates.0.value","left":{"of":"goal","minus":"now","over":"worth"}},
             "shownWhen":"goal","current":"now","target":"goal","everySeconds":1,"topic":"promo-train-events-v1.{channel}"}},
          {"id":"spend","title":"No","source":{"query":"mutation { spend }"}},
          {"id":"newer","version":2,"title":"For later apps"},
          {"id":"untitled"},
          {"id":"unsafe","title":"Notice","link":"intent://x","style":{"background":"red","image":"http://a.example/a.png"}},
          {"id":"broken-date","title":"When?","from":"tomorrow"}
        ]}
    """.trimIndent()

    @Test fun `bars that can't be used are left out`() {
        val book = EventBook.parse(example)
        assertEquals(setOf("clips", "sponsors"), book.off)
        assertEquals(listOf("train", "unsafe", "broken-date"), book.bars.map { it.id })
        val unsafe = book.bars[1]
        assertNull(unsafe.link)
        assertNull(unsafe.style.background)
        assertNull(unsafe.style.imageUrl)
        val now = ms("2026-12-26T12:00:00Z")
        assertEquals(listOf("unsafe"), book.barsFor("1", "8", now).map { it.id })
        assertEquals(listOf("train", "unsafe"), book.barsFor("1", "7", now).map { it.id })
        assertEquals(30, book.bars[0].source!!.everySeconds)
    }

    @Test fun `an ID used twice shows one bar`() {
        val bar = """{"id":"a","title":{"en":"A"}}"""
        val book = EventBook.parse("""{"bars":[$bar,$bar]}""")
        assertEquals(2, book.bars.size)
        assertEquals(1, book.barsFor("1", null, 0).size)
    }

    @Test fun `a bar's values are worked out of the answer`() {
        val source = EventBook.parse(example).bars[0].source!!
        fun read(json: String) = source.read(TwitchJson.parseToJsonElement(json).jsonObject)
        val v = read("""{"channel":{"train":{"progress":{"level":{"value":3},"goal":6500,"now":5400},"rates":[{"value":500}]}}}""")!!
        assertEquals("2", v["level"])
        assertEquals("3", v["left"])
        assertEquals("3 more to Level 3", EventBar.fill("{left} more to Level {next}", v))
        assertNull(EventBar.fill("{left} {what}", v))
        assertNull(read("""{"channel":{"train":null}}"""))
        // Nothing to divide by: no "left", the rest is there.
        assertNull(read("""{"channel":{"train":{"progress":{"level":{"value":3},"goal":1,"now":0},"rates":[]}}}""")!!["left"])
    }

    @Test fun `questions only read`() {
        assertTrue(EventBar.Source.reads("query(\$id: ID!) { channel(id: \$id) { subscriptions } }"))
        assertFalse(EventBar.Source.reads("query A { a } mutation B { b }"))
        assertFalse(EventBar.Source.reads("{ channel }"))
        assertFalse(EventBar.Source.reads("subscription { a }"))
    }

    @Test fun `a bar's question goes out without a login, and only a question`() = runBlocking {
        val server = MockWebServer()
        server.start()
        try {
            server.enqueue(MockResponse.Builder().body("""{"data":{"channel":{"train":null}}}""").build())
            val gql = EventBarGql(OkHttpClient(), server.url("/gql").toString())
            val source = EventBook.parse(example).bars[0].source!!
            assertNull(gql.read(source, "42"))
            val sent = server.takeRequest()
            assertNull(sent.headers["Authorization"])
            assertTrue(sent.body!!.utf8().contains("\"id\":\"42\""))
            // Should one slip past the check of the book, the client still refuses it.
            val refused = runCatching { gql.read(source.copy(query = "mutation { spend }"), "42") }.exceptionOrNull()
            assertTrue(refused is NotSentException)
            assertEquals(1, server.requestCount)
        } finally {
            server.close()
        }
    }
}
