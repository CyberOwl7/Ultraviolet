package app.ultraviolet.twitch

import app.ultraviolet.twitch.chat.ChatEvent
import app.ultraviolet.twitch.chat.ChatLogArchive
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
import org.junit.Test
import java.io.IOException
import java.time.LocalDate

class ChatLogArchiveTest {
    private val server = MockWebServer().apply { start() }

    @After fun tearDown() = server.close()

    private fun line(id: String, ts: Long) = "@badge-info=;badges=;color=#1E90FF;display-name=Bob;emotes=;id=$id;room-id=71092938;" +
        "tmi-sent-ts=$ts;user-id=1 :bob!bob@bob.tmi.twitch.tv PRIVMSG #xqc :hello $id"

    @Test fun `log days come newest first, numbers as strings or numbers, entries without a day skipped`() {
        val days = ChatLogArchive.parseDays(
            """{"availableLogs":[{"year":"2026","month":"12","day":"1"},{"year":2026,"month":12,"day":14},{"year":"2026","month":"11"}]}""",
        )
        assertEquals(listOf(LocalDate.of(2026, 12, 14), LocalDate.of(2026, 12, 1)), days)
        assertEquals(emptyList<LocalDate>(), ChatLogArchive.parseDays("not json"))
    }

    @Test fun `asks for the channel's days and treats 404 as not logged`() = runTest {
        server.enqueue(MockResponse.Builder().body("""{"availableLogs":[{"year":"2026","month":"12","day":"14"}]}""").build())
        server.enqueue(MockResponse.Builder().code(404).build())
        val archive = ChatLogArchive(OkHttpClient())
        val base = server.url("/").toString()
        assertEquals(listOf(LocalDate.of(2026, 12, 14)), archive.days(base, "XQC"))
        val request = server.takeRequest()
        assertEquals("/list", request.url.encodedPath)
        assertEquals("xqc", request.url.queryParameter("channel"))
        assertEquals(emptyList<LocalDate>(), archive.days(base, "nobody"))
    }

    @Test fun `a day's page is read as raw IRC lines, newest first, with limit and offset`() = runTest {
        server.enqueue(MockResponse.Builder().body(line("b", 2_000) + "\n" + line("a", 1_000) + "\n").build())
        val page = ChatLogArchive(OkHttpClient()).page(server.url("/").toString() + "/", "XQC", LocalDate.of(2026, 3, 5), limit = 200, offset = 400)
        assertEquals(2, page.lineCount)
        assertEquals(listOf("b", "a"), page.events.map { (it as ChatEvent.Message).message.id })
        val request = server.takeRequest()
        assertEquals("/channel/xqc/2026/3/5", request.url.encodedPath)
        assertEquals("200", request.url.queryParameter("limit"))
        assertEquals("400", request.url.queryParameter("offset"))
        assertTrue("raw" in request.url.queryParameterNames)
        assertTrue("reverse" in request.url.queryParameterNames)
    }

    @Test fun `a last line without an end is read, one that never ends isn't`() = runTest {
        val archive = ChatLogArchive(OkHttpClient())
        suspend fun page(body: String): ChatLogArchive.Page {
            server.enqueue(MockResponse.Builder().body(body).build())
            return archive.page(server.url("/").toString(), "xqc", LocalDate.of(2026, 3, 5), limit = 200, offset = 0)
        }
        assertEquals(2, page(line("b", 2_000) + "\r\n\n" + line("a", 1_000)).lineCount)
        assertEquals(0, page("").lineCount)
        assertTrue(runCatching { page("x".repeat(1_000_000)) }.exceptionOrNull() is IOException)
    }

    @Test fun `finds where chat older than a time starts on a busy day`() = runTest {
        // 1,000 lines a second apart, newest first as the service sends them with reverse.
        val newestFirst = (999 downTo 0).map { line("m$it", it * 1_000L) }
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val offset = request.url.queryParameter("offset")?.toInt() ?: 0
                val limit = request.url.queryParameter("limit")!!.toInt()
                return MockResponse.Builder().body(newestFirst.drop(offset).take(limit).joinToString("\n")).build()
            }
        }
        val archive = ChatLogArchive(OkHttpClient())
        val base = server.url("/").toString()
        val day = LocalDate.of(2026, 3, 5)
        // Older than 700 s: m699 and before, which is 300 lines back.
        assertEquals(300, archive.seekBefore(base, "xqc", day, before = 700_000, step = 50))
        assertEquals(0, archive.seekBefore(base, "xqc", day, before = 2_000_000, step = 50))
        assertEquals(1_000, archive.seekBefore(base, "xqc", day, before = 0, step = 50))
    }

    @Test fun `a seek cut short goes on where it stopped, and can stop within a tolerance`() = runTest {
        val newestFirst = (999 downTo 0).map { line("m$it", it * 1_000L) }
        val requests = java.util.concurrent.atomic.AtomicInteger()
        var failAfter = 3
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                if (requests.incrementAndGet() > failAfter) return MockResponse.Builder().code(500).build()
                val offset = request.url.queryParameter("offset")?.toInt() ?: 0
                val limit = request.url.queryParameter("limit")!!.toInt()
                return MockResponse.Builder().body(newestFirst.drop(offset).take(limit).joinToString("\n")).build()
            }
        }
        val archive = ChatLogArchive(OkHttpClient())
        val base = server.url("/").toString()
        val day = LocalDate.of(2026, 3, 5)
        val seek = ChatLogArchive.Seek()
        val cut = runCatching { archive.seekBefore(base, "xqc", day, before = 700_000, step = 50, tolerance = 100, seek = seek) }
        assertTrue(cut.isFailure)
        failAfter = Int.MAX_VALUE
        requests.set(0)
        val offset = archive.seekBefore(base, "xqc", day, before = 700_000, step = 50, tolerance = 100, seek = seek)
        assertTrue("offset $offset", offset <= 300 && 300 - offset < 100)
        val resumed = requests.get()
        requests.set(0)
        archive.seekBefore(base, "xqc", day, before = 700_000, step = 50, tolerance = 100)
        assertTrue("resumed $resumed, fresh ${requests.get()}", resumed < requests.get())
        // Asked again, the answer is kept.
        requests.set(0)
        assertEquals(offset, archive.seekBefore(base, "xqc", day, before = 700_000, step = 50, tolerance = 100, seek = seek))
        assertEquals(0, requests.get())
    }

    @Test fun `service addresses are checked`() {
        assertTrue(ChatLogArchive.isValidUrl("https://logs.ivr.fi/"))
        assertFalse(ChatLogArchive.isValidUrl("logs.ivr.fi"))
        assertFalse(ChatLogArchive.isValidUrl(""))
    }
}
