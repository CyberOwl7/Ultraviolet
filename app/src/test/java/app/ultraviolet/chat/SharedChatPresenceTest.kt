package app.ultraviolet.chat

import app.ultraviolet.chat.SharedChatPresence.State
import app.ultraviolet.twitch.chat.ChatEvent
import app.ultraviolet.twitch.chat.ChatMessage
import app.ultraviolet.twitch.chat.SharedChatSession
import app.ultraviolet.twitch.chat.SharedChatSession.Participant
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.IOException

@OptIn(ExperimentalCoroutinesApi::class)
class SharedChatPresenceTest {
    private val session = SharedChatSession("s", "me", listOf(Participant("me"), Participant("other")))
    private var answer: () -> SharedChatSession? = { null }
    private var asked = 0

    private fun TestScope.signedIn() = SharedChatPresence(backgroundScope) { asked++; answer() }
    private fun TestScope.guest() = SharedChatPresence(backgroundScope, null)
    private fun TestScope.pass(ms: Long) { advanceTimeBy(ms); runCurrent() }

    @Test fun `signed in a message from another channel is no shared chat when Twitch says there is none`() = runTest {
        val p = signedIn()
        p.arrivedFrom("other")
        runCurrent()
        assertEquals(State(), p.state.value)
        repeat(20) { p.arrivedFrom("other") }
        runCurrent()
        assertEquals(1, asked)
    }

    @Test fun `a shared chat Twitch never told of is found by its messages`() = runTest {
        val p = signedIn()
        answer = { session }
        p.arrivedFrom("other")
        runCurrent()
        assertEquals(State(session), p.state.value)
    }

    @Test fun `it ends by event, by a check, and when one channel is left`() = runTest {
        val p = signedIn()
        p.told(session)
        p.told(null)
        assertEquals(State(), p.state.value)
        p.told(session)
        p.told(session.copy(participants = listOf(Participant("me"))))
        assertEquals(State(), p.state.value)
        p.told(session)
        p.check()
        assertEquals(State(), p.state.value)
    }

    @Test fun `an end that is never told is noticed after a while, and then nothing is asked any more`() = runTest {
        val p = signedIn()
        p.told(session)
        pass(SharedChatPresence.RECHECK_MS)
        assertEquals(State(), p.state.value)
        pass(SharedChatPresence.RECHECK_MS * 5)
        assertEquals(1, asked)
    }

    @Test fun `a failed check keeps the session, without one the live messages count until Twitch answers`() = runTest {
        val p = signedIn()
        answer = { throw IOException() }
        p.told(session)
        p.check()
        assertEquals(State(session), p.state.value)
        p.told(null)
        p.arrivedFrom("other")
        runCurrent()
        assertEquals(State(sources = setOf("other")), p.state.value)
        answer = { null }
        p.check()
        assertEquals(State(), p.state.value)
    }

    @Test fun `an answer overtaken by an event is dropped`() = runTest {
        lateinit var p: SharedChatPresence
        p = SharedChatPresence(backgroundScope) { p.told(null); session }
        p.check()
        assertEquals(State(), p.state.value)
    }

    @Test fun `for guests a channel counts until it is quiet`() = runTest {
        val p = guest()
        p.arrivedFrom("a")
        p.arrivedFrom("b")
        runCurrent()
        assertEquals(State(sources = setOf("a", "b")), p.state.value)
        pass(SharedChatPresence.QUIET_MS - 1_000)
        p.arrivedFrom("a")
        pass(1_000)
        assertEquals(State(sources = setOf("a")), p.state.value)
        pass(SharedChatPresence.QUIET_MS)
        assertEquals(State(), p.state.value)
        p.arrivedFrom("b")
        assertEquals(State(sources = setOf("b")), p.state.value)
    }

    @Test fun `only live messages from another channel name a source`() {
        fun message(source: String?) = ChatMessage("1", "me", "u", "u", "U", "", emptyList(), emptyList(), "hi", "text", 0, null, source, "")
        assertEquals("other", SharedChatPresence.sourceOf(ChatEvent.Message(message("other"))))
        assertNull(SharedChatPresence.sourceOf(ChatEvent.Message(message("me"))))
        assertNull(SharedChatPresence.sourceOf(ChatEvent.Message(message(null))))
        assertNull(SharedChatPresence.sourceOf(ChatEvent.Backfill(listOf(ChatEvent.Message(message("other"))))))
    }
}
