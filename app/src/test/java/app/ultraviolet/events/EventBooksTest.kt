package app.ultraviolet.events

import app.ultraviolet.twitch.events.ChannelNow
import app.ultraviolet.twitch.events.ChannelNowGql.Part
import app.ultraviolet.twitch.events.EventBook
import app.ultraviolet.twitch.events.GiftEvent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class EventBooksTest {
    @get:Rule val folder = TemporaryFolder()
    /** GitHub's answers to come (code, text, ETag), and what it was asked. */
    private val answers = ArrayDeque<Triple<Int, String, String?>>()
    private val asked = mutableListOf<Request>()
    private val http = OkHttpClient.Builder().addInterceptor { chain ->
        asked += chain.request()
        val (code, body, etag) = answers.removeFirst()
        Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(code).message("").body(body.toResponseBody())
            .apply { if (etag != null) header("ETag", etag) }.build()
    }.build()
    private fun answer(code: Int = 200, body: String = "", etag: String? = null) = answers.addLast(Triple(code, body, etag))
    private var now = 10 * EventBooks.RECHECK_MS

    private fun book(id: String) = """{"bars":[{"id":"$id","title":"T"}]}"""
    private fun books(file: File = File(folder.root, "book"), packaged: () -> String = { book("packaged") }) =
        EventBooks(http, CoroutineScope(Dispatchers.Unconfined), "https://events.example/events.json", file, packaged) { now }
    private val EventBooks.ids get() = book.value.bars.map { it.id }

    @Test fun `the app's copy, then GitHub's, then only what changed`() = runBlocking {
        val books = books()
        answer(500)
        books.update()
        assertEquals(listOf("packaged"), books.ids)
        // Not asked again at once.
        books.update()
        assertEquals(1, asked.size)

        now += EventBooks.RETRY_MS
        answer(body = book("fetched"), etag = "\"one\"")
        books.update()
        assertEquals(listOf("fetched"), books.ids)
        now += EventBooks.RECHECK_MS - 1
        books.update()
        assertEquals(2, asked.size)

        now += 1
        answer(304)
        books.update()
        assertEquals(listOf("fetched"), books.ids)
        assertEquals("\"one\"", asked.last().headers["If-None-Match"])

        // The next start of the app has it without asking first.
        answer(304)
        val again = books()
        again.update()
        assertEquals(listOf("fetched"), again.ids)
        assertEquals("\"one\"", asked.last().headers["If-None-Match"])
    }

    @Test fun `nonsense is not taken`() = runBlocking {
        val file = File(folder.root, "book").apply { writeText("\"mark\"\nnot json") }
        val books = books(file)
        answer(body = "<html>")
        books.update()
        assertEquals(listOf("packaged"), books.ids)
        assertNull(asked.last().headers["If-None-Match"])
        assertEquals("\"mark\"\nnot json", file.readText())
        // Nor is anything without a copy in the app a crash.
        answer(404)
        val none = books(File(folder.root, "none")) { error("missing") }
        none.update()
        assertEquals(EventBook(), none.book.value)
    }

    @Test fun `what is asked follows the switches and the book`() {
        val all = EventPrefs.Kind.entries.toSet()
        assertEquals(Part.entries.toSet(), ChannelEvents.parts(all, emptySet()))
        assertEquals(setOf(Part.Goals), ChannelEvents.parts(setOf(EventPrefs.Kind.Goals, EventPrefs.Kind.Extensions), setOf("charity")))
        assertEquals(Part.entries.toSet() - Part.Gifts, ChannelEvents.parts(all, setOf("gifts", "unknown")))
        assertEquals(emptySet<Part>(), ChannelEvents.parts(emptySet(), emptySet()))
    }

    @Test fun `an older answer doesn't take gifts back`() {
        val live = GiftEvent("a", filling = 4, goal = 9000, progress = 500, total = 11_000, giftWorth = 500, endsAtMillis = null)
        val old = live.copy(filling = 3, progress = 6000, total = 10_000, partnerShown = true)
        val merged = ChannelEvents.newer(ChannelNow(live), ChannelNow(old)).gifts!!
        assertEquals(live.copy(partnerShown = true), merged)
        assertEquals(old.copy(id = "b"), ChannelEvents.newer(ChannelNow(live), ChannelNow(old.copy(id = "b"))).gifts)
        assertNull(ChannelEvents.newer(ChannelNow(live), ChannelNow()).gifts)
    }
}
