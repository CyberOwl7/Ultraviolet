package app.ultraviolet.mod

import app.ultraviolet.mod.db.StoredMessage
import app.ultraviolet.twitch.moderation.ModEvent
import app.ultraviolet.twitch.moderation.ModLog
import app.ultraviolet.twitch.moderation.ModLogEntry
import app.ultraviolet.twitch.moderation.UserRef
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.Instant

class RemovedMessageTest {
    private val start = Instant.parse("2026-12-25T10:00:00Z")
    private fun user(name: String) = UserRef(name, name, name)
    private fun message(id: String, user: String, minute: Long) =
        StoredMessage(id, "c", user, user, user, "text $id", start.plusSeconds(60 * minute).toEpochMilli(), deleted = true)

    private fun entry(action: String, minute: Long, target: String? = null, messageId: String? = null, text: String? = null): ModLogEntry = ModLog.entry(
        ModEvent.Action("c", action, user("mod$minute"), target?.let(::user), null, null, messageId, text, null, null, emptyList(), null, null, start.plusSeconds(60 * minute).toString()),
    )!!

    private fun by(r: RemovedMessage) = (r.removal?.event as? ModEvent.Action)?.moderator?.name

    @Test fun `who removed it`() {
        val found = RemovedMessage.join(
            listOf(message("own", "ann", 1), message("one", "bob", 2), message("spam", "bob", 3), message("late", "bob", 9), message("cleared", "cat", 4)),
            listOf(
                entry("timeout", 5, target = "bob"), entry("ban", 8, target = "bob"), entry("delete", 3, target = "bob", messageId = "one"),
                entry("clear", 7), entry("ban", 6, target = "dan"),
            ),
        ).associate { it.message.id to by(it) }
        // A deletion says so itself; otherwise the first thing after it that takes a message away.
        assertEquals(mapOf("own" to "mod7", "one" to "mod3", "spam" to "mod5", "late" to null, "cleared" to "mod7"), found)
    }

    @Test fun `a ban doesn't reach back for days`() {
        assertEquals(null, RemovedMessage.join(listOf(message("old", "bob", 0)), listOf(entry("ban", 24 * 60, target = "bob"))).single().removal)
    }

    @Test fun `deletions the phone never saw the message of are there too, the latest first`() {
        val list = RemovedMessage.join(
            listOf(message("a", "bob", 1), message("b", "bob", 2)),
            listOf(entry("delete", 9, target = "ann", messageId = "x", text = "gone"), entry("timeout", 5, target = "bob")),
        )
        assertEquals(listOf("x", "b", "a"), list.map { it.message.id })
        assertEquals("gone", list.first().message.text)
    }
}
