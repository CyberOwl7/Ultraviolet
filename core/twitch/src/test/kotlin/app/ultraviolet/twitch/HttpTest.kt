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
