package app.ultraviolet.twitch

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import okhttp3.Request
import okio.Buffer
import okio.GzipSink
import okio.buffer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Test
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** The app asks Twitch from its main thread: reading and parsing the answers must not happen there. */
class HttpTest {
    private val server = MockWebServer().apply { start() }
    private val http = OkHttpClient()
    private val main = Executors.newSingleThreadExecutor()

    @After fun tearDown() {
        main.shutdownNow()
        server.close()
    }

    private fun call() = http.newCall(Request.Builder().url(server.url("/")).build())

    @Test
    fun `answers are read and parsed off the caller's thread`() = runBlocking {
        server.enqueue(MockResponse.Builder().body("hello").build())
        withContext(main.asCoroutineDispatcher()) {
            val caller = Thread.currentThread()
            val text = call().await {
                assertNotSame(caller, Thread.currentThread())
                it.body.string()
            }
            assertEquals("hello", text)
            assertSame(caller, Thread.currentThread())
            parsing { assertNotSame(caller, Thread.currentThread()) }
            assertSame(caller, Thread.currentThread())
        }
    }

    @Test
    fun `an error while reading reaches the caller`() {
        server.enqueue(MockResponse.Builder().body("hello").build())
        val e = assertThrows(IOException::class.java) { runBlocking { call().await<String> { throw IOException("broken") } } }
        assertEquals("broken", e.message)
    }

    @Test
    fun `an answer without an end isn't read into memory`() {
        fun gzipped(bytes: Int) = Buffer().also { b -> GzipSink(b).buffer().use { it.write(ByteArray(bytes) { 'a'.code.toByte() }) } }
        fun read(max: Long) = call().execute().use { it.body.text(max) }
        server.enqueue(MockResponse.Builder().body("a".repeat(1000)).build())
        assertEquals(1000, read(1000).length)
        server.enqueue(MockResponse.Builder().body("a".repeat(1001)).build())
        assertThrows(IOException::class.java) { read(1000) }
        // Small on the way, big once unpacked.
        server.enqueue(MockResponse.Builder().addHeader("Content-Encoding", "gzip").body(gzipped(5_000_000)).build())
        assertThrows(IOException::class.java) { read(1_000_000) }
        server.enqueue(MockResponse.Builder().addHeader("Content-Encoding", "gzip").body(gzipped(1_000_000)).build())
        assertEquals(1_000_000, read(1_000_000).length)
    }

    @Test
    fun `cancelling while the answer is read cancels the call`() = runBlocking {
        server.enqueue(MockResponse.Builder().body("hello").build())
        val reading = CountDownLatch(1)
        val go = CountDownLatch(1)
        val call = call()
        val job = async(main.asCoroutineDispatcher()) {
            call.await {
                reading.countDown()
                go.await(5, TimeUnit.SECONDS)
                it.code
            }
        }
        reading.await(5, TimeUnit.SECONDS)
        job.cancel()
        go.countDown()
        assertThrows(CancellationException::class.java) { runBlocking { job.await() } }
        assertEquals(true, call.isCanceled())
    }
}
