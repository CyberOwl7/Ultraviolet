package app.ultraviolet.twitch

import app.ultraviolet.twitch.chat.ChatEvent
import app.ultraviolet.twitch.chat.NoticeCategory
import app.ultraviolet.twitch.chat.NoticeInfo
import app.ultraviolet.twitch.chat.NoticeStacks
import app.ultraviolet.twitch.chat.SharedChatSession
import app.ultraviolet.twitch.chat.durationText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NoticeStacksTest {
    @Test fun `durations in their two largest units`() {
        assertEquals("30 s", durationText(30))
        assertEquals("1 min 30 s", durationText(90))
        assertEquals("10 min", durationText(600))
        assertEquals("1 h", durationText(3600))
        assertEquals("1 day 1 h", durationText(90_000))
        assertEquals("14 days", durationText(1_209_600))
        assertEquals("0 s", durationText(0))
    }

    @Test fun `names in a row`() {
        assertEquals("A followed", NoticeStacks.text(NoticeStacks.FOLLOW, listOf("A")))
        assertEquals("A and B followed", NoticeStacks.text(NoticeStacks.FOLLOW, listOf("A", "B")))
        assertEquals("A, B and C were banned", NoticeStacks.text(NoticeStacks.BAN, listOf("A", "B", "C")))
        assertEquals("A, B and 3 more were banned", NoticeStacks.text(NoticeStacks.BAN, listOf("A", "B", "C", "D", "E")))
    }

    @Test fun `a removal that says why is a row`() {
        val timeout = NoticeStacks.of(ChatEvent.UserCleared("9", "bob", seconds = 600), "7", 0)!!
        assertEquals("bob was timed out for 10 min", timeout.text)
        assertEquals(NoticeCategory.MODERATION, timeout.info.category)
        assertTrue(NoticeInfo.STACK in timeout.info.params)
        assertEquals("bob was banned", NoticeStacks.of(ChatEvent.UserCleared("9", "bob", banned = true), "7", 0)!!.text)
        assertNull(NoticeStacks.of(ChatEvent.UserCleared("9"), "7", 0))
    }

    @Test fun `who came to and left a Shared Chat`() {
        fun p(id: String) = SharedChatSession.Participant(id, name = "C$id")
        val two = SharedChatSession("s", "1", listOf(p("1"), p("2")))
        assertEquals("Shared Chat: C1, C2", SharedChatSession.changeText(null, two))
        assertNull(SharedChatSession.changeText(two, two))
        assertEquals("C3 joined the Shared Chat; C2 left the Shared Chat", SharedChatSession.changeText(two, two.copy(participants = listOf(p("1"), p("3")))))
        assertEquals("Shared Chat ended", SharedChatSession.changeText(two, null))
    }
}
