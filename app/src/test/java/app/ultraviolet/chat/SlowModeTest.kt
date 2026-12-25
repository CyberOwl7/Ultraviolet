package app.ultraviolet.chat

import app.ultraviolet.twitch.chat.ChatMessage
import app.ultraviolet.ui.channel.waitsForSlowMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SlowModeTest {
    private fun mine(vararg badges: String) = ChatMessage(
        "1", "c", "me", "me", "Me", "", badges.map { ChatMessage.Badge(it, "1") }, emptyList(), "hi", "text", 0, null, null, "",
    )

    @Test fun `counts from the last message`() {
        val slow = SlowMode(seconds = 30, lastSentAt = 100_000)
        assertEquals(30_000L, slow.waitMs(100_000))
        assertEquals(10_500L, slow.waitMs(119_500))
        assertEquals(0L, slow.waitMs(130_000))
        assertEquals("nothing sent yet", 0L, SlowMode(seconds = 30).waitMs(5_000))
        assertEquals("switched off meanwhile", 0L, slow.copy(seconds = 0).waitMs(101_000))
    }

    @Test fun `the streamer, moderators and VIPs don't wait`() {
        val slow = SlowMode(seconds = 30, lastSentAt = 100_000)
        assertEquals(0L, slow.seen(mine("vip"), 100_500).waitMs(101_000))
        assertEquals(0, slow.seen(mine("subscriber", "moderator"), 100_500).applies)
        assertEquals("no VIP any more", 29_000L, slow.copy(exempt = true).seen(mine("subscriber"), 100_500).waitMs(101_000))
    }

    @Test fun `a message sent from somewhere else counts too`() {
        assertEquals(30_000L, SlowMode(seconds = 30, lastSentAt = 100_000).seen(mine(), 200_000).waitMs(200_000))
    }

    @Test fun `Twitch's own number of seconds counts when it turns a message down`() {
        assertEquals(12, SlowMode.secondsIn("msg_slowmode This room is in slow mode and you are sending messages too quickly. You will be able to talk again in 12 seconds."))
        assertEquals(120, SlowMode.secondsIn("This room is in slow mode. Try again in 2 minutes."))
        assertNull(SlowMode.secondsIn("msg_duplicate Your message is identical to the one you sent less than 30 seconds ago."))
        assertNull(SlowMode.secondsIn("This room is in slow mode."))
        assertEquals(7_000L, SlowMode(seconds = 30, refusedUntil = 107_000).waitMs(100_000))
    }

    @Test fun `commands go through, but slash me is a message`() {
        assertTrue(waitsForSlowMode("hello"))
        assertTrue(waitsForSlowMode("//shrug"))
        assertTrue(waitsForSlowMode(" /me waves"))
        assertFalse(waitsForSlowMode("/slow off"))
    }

    @Test fun `sent messages, newest first and each once`() {
        val sent = SentMessages()
        listOf("a", "b ", "a", " ").forEach(sent::add)
        assertEquals(listOf("a", "b"), sent.texts.value)
        repeat(50) { sent.add("m$it") }
        assertEquals(SentMessages.MAX, sent.texts.value.size)
        sent.clear()
        assertEquals(emptyList<String>(), sent.texts.value)
    }

    @Test fun `the arrow keys go through them, but leave a message being written alone`() {
        val sent = listOf("new", "old")
        assertEquals("new", SentMessages.step(sent, "", older = true))
        assertEquals("old", SentMessages.step(sent, "new", older = true))
        assertNull(SentMessages.step(sent, "old", older = true))
        assertEquals("new", SentMessages.step(sent, "old", older = false))
        assertEquals("", SentMessages.step(sent, "new", older = false))
        assertNull(SentMessages.step(sent, "", older = false))
        assertNull(SentMessages.step(sent, "something else", older = true))
        assertNull(SentMessages.step(emptyList(), "", older = true))
    }
}
