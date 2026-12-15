package app.ultraviolet.twitch

import app.ultraviolet.twitch.helix.SentChatMessage
import app.ultraviolet.twitch.helix.SentChatMessage.DropReason
import org.junit.Assert.assertEquals
import org.junit.Test

class SentChatMessageTest {
    @Test fun `drop text prefers the message, then the code`() {
        assertEquals("Slow mode", SentChatMessage(dropReason = DropReason("slow_mode", "Slow mode")).dropText)
        assertEquals("msg_duplicate", SentChatMessage(dropReason = DropReason("msg_duplicate", "")).dropText)
        assertEquals("unknown reason", SentChatMessage(dropReason = DropReason("", " ")).dropText)
        assertEquals("unknown reason", SentChatMessage().dropText)
    }
}
