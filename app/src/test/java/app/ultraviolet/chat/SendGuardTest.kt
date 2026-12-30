package app.ultraviolet.chat

import app.ultraviolet.R
import app.ultraviolet.twitch.TwitchApiException
import app.ultraviolet.ui.mod.ModText
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException

@OptIn(ExperimentalCoroutinesApi::class)
class SendGuardTest {
    private var now = 0L
    private val guard = SendGuard().apply { clock = { now } }
    /** The texts of the questions asked. */
    private val asked = mutableListOf<Int>()
    private var answer = false
    private var delivered = 0

    private suspend fun send(text: String, chat: String = "mia", replyTo: String? = null, outcome: suspend (SendGuard.Attempt) -> Boolean = { true }) =
        guard.send(chat, text, replyTo, ask = { asked += (it.text as ModText.Res).id; answer }) { delivered++; outcome(it) }

    @Test fun `the same message again only goes out after a yes`() = runTest {
        assertTrue(send("hi"))
        assertFalse(send("hi"))
        assertEquals(1, delivered)
        answer = true
        assertTrue(send("hi"))
        assertEquals(2, delivered)
        answer = false
        assertFalse("each time", send("hi"))
        assertEquals(List(3) { R.string.send_again_text }, asked)
    }

    @Test fun `other messages, other chats and later ones go out at once`() = runTest {
        send("hi")
        assertTrue(send("hi", chat = "leo"))
        assertTrue(send("hello"))
        assertTrue("not the last one any more", send("hi"))
        now += SendGuard.WINDOW_MS
        assertTrue(send("hi"))
        assertEquals(emptyList<Int>(), asked)
    }

    @Test fun `the same answer to somebody else is meant, the double of a reply isn't`() = runTest {
        send("thanks", replyTo = "m1")
        assertTrue(send("thanks", replyTo = "m2"))
        assertFalse(send("thanks", replyTo = "m2"))
        assertFalse("the reply is over once sent", send("thanks"))
    }

    @Test fun `a message Twitch turned down can be tried again`() = runTest {
        assertFalse(send("hi") { false })
        assertFalse(send("hi") { it.failed(TwitchApiException(403, "no")); false })
        assertFalse(send("hi") { it.failed(UnknownHostException()); false })
        assertTrue(send("hi"))
        assertEquals(emptyList<Int>(), asked)
        answer = true
        assertFalse("the double was turned down", send("hi") { false })
        answer = false
        assertFalse("the first one still counts", send("hi"))
    }

    @Test fun `asks when nobody knows whether it arrived`() = runTest {
        for (e in listOf(SocketTimeoutException(), IOException("unexpected end of stream"), TwitchApiException(502, ""))) {
            guard.clear()
            asked.clear()
            assertFalse(send("hi") { it.failed(e); false })
            assertFalse(send("hi"))
            assertEquals(listOf(R.string.send_again_unclear), asked)
        }
    }

    @Test fun `asks while the first is on its way, and after its screen went away`() = runTest {
        val twitch = CompletableDeferred<Boolean>()
        val first = launch { send("hi") { twitch.await() } }
        runCurrent()
        assertFalse(send("hi"))
        first.cancel()
        runCurrent()
        assertFalse(send("hi"))
        assertEquals(1, delivered)
        assertEquals(List(2) { R.string.send_again_unclear }, asked)
    }

    @Test fun `what counts as said`() {
        listOf("hi", "/me waves", "/announce hi", "/announceblue hi", "//shrug").forEach { assertTrue(it, isSaid(it)) }
        listOf("/ban bob", "/slow off", "/clear").forEach { assertFalse(it, isSaid(it)) }
    }
}
