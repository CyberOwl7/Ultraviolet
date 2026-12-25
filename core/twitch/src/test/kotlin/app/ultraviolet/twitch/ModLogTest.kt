package app.ultraviolet.twitch

import app.ultraviolet.twitch.moderation.ModEvent
import app.ultraviolet.twitch.moderation.ModLog
import app.ultraviolet.twitch.moderation.ModLogKind
import app.ultraviolet.twitch.moderation.UserRef
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ModLogTest {
    private val mia = UserRef("5", "mia", "Mia")
    private val bob = UserRef("9", "bob", "Bob")
    private val at = "2026-12-25T10:00:00Z"

    private fun action(name: String, target: UserRef? = bob, messageId: String? = null, terms: List<String> = emptyList(), time: String = at) =
        ModEvent.Action("7", name, mia, target, null, null, messageId, null, null, null, terms, null, null, time)

    private fun suspicious(status: String, evasion: String = "unknown", id: String = "m") =
        ModEvent.SuspiciousMessage("7", bob, status, emptyList(), evasion, emptyList(), id, "hello", at)

    private val all = listOf(
        action("timeout"), action("delete", messageId = "m"), action("add_blocked_term", target = null, terms = listOf("rude")), action("slow", target = null),
        ModEvent.AutoModHeld("7", "m", bob, "rude", "automod", "swearing", 3, at),
        ModEvent.AutoModResolved("7", "m", "denied", mia, bob, "rude", at),
        ModEvent.UnbanRequested("7", "u", bob, "sorry", at),
        ModEvent.UnbanResolved("7", "u", bob, mia, "approved", "ok", at),
        ModEvent.SuspicionChanged("7", bob, mia, "restricted", at),
        ModEvent.WarningAcknowledged("7", bob, at),
        ModEvent.AutoModSettingsChanged("7", mia, 2, at),
        ModEvent.ShieldMode("7", true, mia, at),
        suspicious("active_monitoring", "likely"),
    )

    @Test fun `everything a moderator should know is an entry, with its time and what it is about`() {
        val entries = all.map { ModLog.entry(it)!! }
        assertEquals(all.size, entries.map { it.id }.distinct().size)
        assertEquals(setOf(1_798_192_800_000L), entries.map { it.atMillis }.toSet())
        assertEquals(
            listOf(
                ModLogKind.Users, ModLogKind.Messages, ModLogKind.AutoMod, ModLogKind.Channel, ModLogKind.AutoMod, ModLogKind.AutoMod,
                ModLogKind.Users, ModLogKind.Users, ModLogKind.Users, ModLogKind.Users, ModLogKind.AutoMod, ModLogKind.Channel, ModLogKind.Users,
            ),
            entries.map { it.kind },
        )
        assertEquals(listOf(true, true, false, false), entries.take(4).map { it.targetId == "9" })
    }

    @Test fun `the same event again is the same entry, another one isn't`() {
        assertEquals(ModLog.entry(action("timeout"))!!.id, ModLog.entry(action("timeout"))!!.id)
        assertNotEquals(ModLog.entry(action("timeout"))!!.id, ModLog.entry(action("timeout", time = "2026-12-25T10:00:01Z"))!!.id)
        assertNotEquals(ModLog.entry(action("delete", messageId = "a"))!!.id, ModLog.entry(action("delete", messageId = "b"))!!.id)
        // Every message of a monitored user arrives: they are noted once, and again when Twitch says something new.
        assertEquals(ModLog.entry(suspicious("active_monitoring", id = "1"))!!.id, ModLog.entry(suspicious("active_monitoring", id = "2"))!!.id)
        assertNotEquals(ModLog.entry(suspicious("active_monitoring"))!!.id, ModLog.entry(suspicious("active_monitoring", "likely"))!!.id)
    }

    @Test fun `what another event tells, or nobody asks about, is none`() {
        assertNull(ModLog.entry(action("approve_unban_request")))
        assertNull(ModLog.entry(suspicious("none")))
        assertNull(ModLog.entry(ModEvent.AutoModResolved("7", "m", "something new", mia)))
    }

    @Test fun `kept and read again`() {
        all.forEach { assertEquals(it, ModLog.decode(ModLog.encode(it))) }
        assertNull(ModLog.decode("{\"type\":\"unheard of\"}"))
        assertNull(ModLog.decode("{"))
    }

    @Test fun `in words`() {
        val words = all.map { e -> ModLog.words(e) { "${it.moderator.display}: ${it.action}" } }
        assertEquals("Mia: timeout" to null, words[0])
        assertEquals("Held for review (swearing): Bob" to "rude", words[4])
        assertEquals("Mia denied Bob's held message" to "rude", words[5])
        assertEquals("Mia approved Bob's unban request" to "ok", words[7])
        assertEquals("Mia turned Shield Mode on" to null, words[11])
        assertEquals("Suspicious: Bob (likely evading a ban)" to "hello", words[12])
    }
}
