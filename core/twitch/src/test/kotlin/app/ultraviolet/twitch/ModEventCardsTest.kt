package app.ultraviolet.twitch

import app.ultraviolet.twitch.chat.NoticeCategory
import app.ultraviolet.twitch.moderation.ModEvent
import app.ultraviolet.twitch.moderation.ModEventCards
import app.ultraviolet.twitch.moderation.UserRef
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ModEventCardsTest {
    private val cards = ModEventCards("7", { 1_000 }) { "${it.moderator.display}: ${it.action}" }
    private val mia = UserRef("5", "mia", "Mia")
    private val bob = UserRef("9", "bob", "Bob")

    private fun action(name: String) =
        ModEvent.Action("7", name, mia, bob, null, null, null, null, null, null, emptyList(), null, null, "2026-12-23T10:00:00Z")

    @Test fun `mod log entries, except what another event tells`() {
        val row = cards.of(action("timeout"))!!
        assertEquals("Mia: timeout", row.text)
        assertEquals(NoticeCategory.MODERATION, row.info.category)
        assertEquals("bob", row.info.login)
        assertNull(cards.of(action("timeout")))
        // Chat says that slow mode is on; only this says who turned it on.
        listOf("slow", "clear", "raid").forEach { assertEquals("Mia: $it", cards.of(action(it))!!.text) }
        listOf("approve_unban_request", "deny_unban_request").forEach { assertNull(cards.of(action(it))) }
    }

    @Test fun `a held message and what became of it`() {
        val held = cards.of(ModEvent.AutoModHeld("7", "m", bob, "something rude", "automod", "sex_based_terms", 3, "2026-12-23T10:00:00Z"))!!
        assertEquals("Held for review (sex based terms): Bob", held.text)
        assertEquals("something rude", held.info.params["detail"])
        assertEquals("m", held.info.params[ModEventCards.HELD_MESSAGE])
        assertEquals("Mia denied Bob's held message", cards.of(ModEvent.AutoModResolved("7", "m", "denied", mia))!!.text)
        assertEquals("A held message expired without a decision", cards.of(ModEvent.AutoModResolved("7", "n", "expired", null))!!.text)
    }

    @Test fun `unban requests`() {
        val asked = cards.of(ModEvent.UnbanRequested("7", "u", bob, "sorry", "2026-12-23T10:00:00Z"))!!
        assertEquals("Bob asks to be unbanned" to "sorry", asked.text to asked.info.params["detail"])
        assertEquals("Mia approved Bob's unban request", cards.of(ModEvent.UnbanResolved("7", "u", bob, mia, "approved", null))!!.text)
        assertEquals("Bob withdrew the unban request", cards.of(ModEvent.UnbanResolved("7", "v", bob, null, "canceled", null))!!.text)
    }

    @Test fun `a restricted user's messages each, a monitored user once`() {
        fun message(id: String, status: String, evasion: String = "unknown") =
            cards.of(ModEvent.SuspiciousMessage("7", bob, status, emptyList(), evasion, emptyList(), id, "hello", "2026-12-23T10:00:00Z"))
        val first = message("1", "restricted", "likely")!!
        assertEquals("Restricted: Bob (likely evading a ban)" to "hello", first.text to first.info.params["detail"])
        assertEquals("Restricted: Bob", message("2", "restricted")!!.text)
        val monitored = message("3", "active_monitoring")!!
        assertEquals("Suspicious: Bob", monitored.text)
        assertNull(monitored.info.params["detail"]) // the message itself is in chat
        assertNull(message("4", "active_monitoring"))
        assertNull(message("5", "none"))
    }

    @Test fun `the rest`() {
        assertEquals("Mia turned Shield Mode on", cards.of(ModEvent.ShieldMode("7", true, mia))!!.text)
        assertEquals("Mia changed the AutoMod settings: level 2", cards.of(ModEvent.AutoModSettingsChanged("7", mia, 2, "t"))!!.text)
        assertEquals("Bob has read the warning", cards.of(ModEvent.WarningAcknowledged("7", bob, "t"))!!.text)
        assertEquals("Mia ended the restrictions on Bob", cards.of(ModEvent.SuspicionChanged("7", bob, mia, "none", "t"))!!.text)
    }
}
