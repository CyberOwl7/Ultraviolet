package app.ultraviolet.chat

import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BackgroundChatTest {
    private class FakeKeepAlive : ChatKeepAlive {
        val log = mutableListOf<String>()
        override fun start(untilMs: Long?, pip: Boolean) { log += if (pip) "start:pip" else "start:${untilMs ?: "always"}" }
        override fun update(untilMs: Long?) { log += "update:${untilMs ?: "always"}" }
        override fun stop() { log += "stop" }
    }

    private fun TestScope.policy(minutes: Int, keepAlive: FakeKeepAlive) =
        BackgroundChatPolicy(backgroundScope, { minutes }, keepAlive, wallClock = { 1_000L })

    @Test fun `chat stays connected for the chosen time, then lets go, and reconnects on return`() = runTest {
        val keepAlive = FakeKeepAlive()
        val p = policy(BackgroundChatPolicy.DEFAULT_MINUTES, keepAlive)
        p.opened()
        p.leaving()
        p.hidden()
        advanceTimeBy(5 * 60_000L - 1)
        runCurrent()
        assertTrue(p.connected.value)
        advanceTimeBy(2)
        runCurrent()
        assertFalse(p.connected.value)
        assertEquals(listOf("start:${1_000L + 5 * 60_000L}", "stop"), keepAlive.log)
        p.shown()
        assertTrue(p.connected.value)
    }

    @Test fun `always keeps it connected until the user is back`() = runTest {
        val keepAlive = FakeKeepAlive()
        val p = policy(BackgroundChatPolicy.ALWAYS, keepAlive)
        p.opened()
        p.leaving()
        p.hidden()
        advanceTimeBy(24 * 60 * 60_000L)
        runCurrent()
        assertTrue(p.connected.value)
        assertEquals(listOf("start:always"), keepAlive.log)
        p.disconnectNow()
        assertFalse(p.connected.value)
    }

    @Test fun `returning in time keeps it connected, and with no chat open, nothing kept alive`() = runTest {
        val keepAlive = FakeKeepAlive()
        val p = policy(10, keepAlive)
        p.leaving()
        p.hidden()
        assertTrue(keepAlive.log.isEmpty())
        p.opened()
        p.leaving()
        p.hidden()
        advanceTimeBy(9 * 60_000L)
        p.shown()
        advanceTimeBy(5 * 60_000L)
        runCurrent()
        assertTrue(p.connected.value)
        p.closed()
        assertEquals("stop", keepAlive.log.last())
    }

    @Test fun `in PiP chat stays connected until the window closes, then the clock starts`() = runTest {
        val keepAlive = FakeKeepAlive()
        var now = 1_000L
        val p = BackgroundChatPolicy(backgroundScope, { 5 }, keepAlive, wallClock = { now })
        p.opened()
        p.leaving(pip = true)
        advanceTimeBy(60 * 60_000L) // an hour of watching in the PiP window
        runCurrent()
        assertTrue(p.connected.value)
        now += 60 * 60_000L
        p.hidden() // the window closed
        advanceTimeBy(5 * 60_000L - 1)
        runCurrent()
        assertTrue(p.connected.value)
        advanceTimeBy(2)
        runCurrent()
        assertFalse(p.connected.value)
        assertEquals(listOf("start:pip", "update:${now + 5 * 60_000L}", "stop"), keepAlive.log)
    }

    @Test fun `the notification's Disconnect button works in PiP too`() = runTest {
        val keepAlive = FakeKeepAlive()
        val p = policy(BackgroundChatPolicy.DEFAULT_MINUTES, keepAlive)
        p.opened()
        p.leaving(pip = true)
        p.disconnectNow()
        assertFalse(p.connected.value)
        p.shown() // the window expanded back into the app
        assertTrue(p.connected.value)
    }

    @Test fun `stored choices are kept to what Settings offers`() {
        assertEquals(5, ChatDisplaySettings.backgroundMinutes(null))
        assertEquals(5, ChatDisplaySettings.backgroundMinutes(1))
        assertEquals(30, ChatDisplaySettings.backgroundMinutes(30))
        assertEquals(BackgroundChatPolicy.ALWAYS, ChatDisplaySettings.backgroundMinutes(BackgroundChatPolicy.ALWAYS))
    }
}
