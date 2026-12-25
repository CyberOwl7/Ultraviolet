package app.ultraviolet.chat

import app.ultraviolet.twitch.chat.ChatEvent
import app.ultraviolet.twitch.chat.ChatMessage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HeldChatTest {
    private val held = HeldChat<String>()

    private fun due(now: Long, waitMs: Long) = generateSequence { held.due(now, waitMs) }.toList()

    @Test fun `nothing is held while there is nothing to wait for`() {
        assertFalse(held.hold("a", now = 0, waitMs = 0))
        assertTrue(held.isEmpty)
    }

    @Test fun `each comes out as late as it should be`() {
        held.hold("a", 1_000, 17_000)
        held.hold("b", 3_000, 17_000)
        assertEquals(emptyList<String>(), due(17_900, 17_000))
        assertEquals(listOf("a"), due(18_000, 17_000))
        assertEquals(listOf("b"), due(20_000, 17_000))
        assertTrue(held.isEmpty)
    }

    @Test fun `a shorter wait lets go of what is due by then, in order`() {
        held.hold("a", 1_000, 17_000)
        held.hold("b", 3_000, 17_000)
        held.hold("c", 6_000, 17_000)
        assertEquals(listOf("a", "b"), due(8_000, 5_000))
        // Not past the one that still waits, though it needn't wait itself.
        assertTrue(held.hold("d", 8_000, 0))
        assertEquals(listOf("c", "d"), due(8_000, 0))
    }

    @Test fun `a chat too busy to keep lets the oldest go`() {
        val small = HeldChat<Int>(max = 2)
        repeat(4) { small.hold(it, 0, 60_000) }
        assertEquals(listOf(0, 1), generateSequence { small.due(0, 60_000) }.toList())
    }

    @Test fun `the user's own messages and the connection's state never wait`() {
        fun message(from: String) = ChatEvent.Message(
            ChatMessage("1", "c", from, from, from, "", emptyList(), emptyList(), "hi", "text", 0, null, null, ""),
        )
        assertFalse(message("me").waitsForVideo("me"))
        assertTrue(message("someone").waitsForVideo("me"))
        assertTrue(message("someone").waitsForVideo(null))
        assertTrue(ChatEvent.ChatCleared.waitsForVideo("me"))
        assertFalse(ChatEvent.Connected.waitsForVideo("me"))
        assertFalse(ChatEvent.Info("Chat is now: slow mode").waitsForVideo("me"))
    }
}
