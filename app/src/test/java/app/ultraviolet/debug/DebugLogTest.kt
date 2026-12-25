package app.ultraviolet.debug

import app.ultraviolet.twitch.TwitchApiException
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.IOException

class DebugLogTest {
    @Before fun setUp() {
        DebugLog.logcat = false
        DebugLog.clear()
    }

    @After fun tearDown() = DebugLog.clear()

    @Test
    fun `keeps only the newest entries`() {
        repeat(DebugLog.CAPACITY + 7) { DebugLog.log("t", "event $it") }
        val entries = DebugLog.entries()
        assertEquals(DebugLog.CAPACITY, entries.size)
        assertEquals("event 7", entries.first().message)
        assertEquals("event ${DebugLog.CAPACITY + 6}", entries.last().message)
    }

    @Test
    fun `redacts what is logged`() {
        DebugLog.error("auth", "Request with Authorization: OAuth abcdefghij0123456789abcdefghij failed")
        val message = DebugLog.entries().single().message
        assertFalse(message, "abcdefghij0123456789abcdefghij" in message)
        assertEquals(DebugLog.Level.Error, DebugLog.entries().single().level)
    }

    @Test
    fun `errors are described with their cause`() {
        DebugLog.error("net", "Network error", IOException("timeout", IllegalStateException("socket closed")))
        val message = DebugLog.entries().single().message
        assertEquals("Network error: IOException (cause IllegalStateException)", message) // never their messages
    }

    @Test
    fun `a reason is told without quoting it`() {
        assertEquals("HTTP 403", DebugLog.reason("HTTP 403: the user somebody is banned"))
        assertEquals("TRANSACTION_IN_PROGRESS", DebugLog.reason("Refused: TRANSACTION_IN_PROGRESS"))
        assertEquals("host not found", DebugLog.reason("Unable to resolve host \"example.org\""))
        assertEquals("timed out", DebugLog.reason("timeout"))
        assertEquals("connection failed", DebugLog.reason("Failed to connect to example.org/10.0.0.1:443"))
        assertEquals("refused or failed", DebugLog.reason("You cannot whisper to somebody"))
    }

    @Test
    fun `the kind of a failure leaves its message out`() {
        assertEquals("HTTP 503", DebugLog.kind(TwitchApiException(503, "secret answer")))
        assertEquals("IOException", DebugLog.kind(IOException("host.example")))
    }

    @Test
    fun `formats a line with time, level and tag`() {
        DebugLog.clock = { 0L }
        try {
            DebugLog.warn("chat", "Reconnecting")
            assertTrue(DebugLog.entries().single().format().matches(Regex("\\d\\d:\\d\\d:\\d\\d\\.\\d{3} W \\[chat] Reconnecting")))
        } finally {
            DebugLog.clock = System::currentTimeMillis
        }
    }
}
