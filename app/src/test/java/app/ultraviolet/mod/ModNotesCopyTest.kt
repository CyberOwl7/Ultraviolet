package app.ultraviolet.mod

import app.ultraviolet.mod.db.ModNote
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ModNotesCopyTest {
    private fun note(id: Long, user: String, text: String, at: Long = 1) =
        ModNote(id = id, channelId = "c", userId = user, userLogin = "login$user", text = text, createdAt = at)

    @Test fun `putting notes back adds the missing ones only`() {
        val all = listOf(note(1, "a", "spams"), note(2, "a", "spams", at = 2), note(3, "b", "regular"))
        val copies = NoteCopy.decode(NoteCopy.encode(all))!!
        assertEquals(all.map { it.copy(id = 0) }, NoteCopy.missing(copies, emptyList()))
        // One is still there (under another number and with a changed name), one was added since.
        val now = listOf(note(7, "b", "regular").copy(userLogin = "renamed"), note(8, "d", "new"))
        assertEquals(listOf(1L, 2L), NoteCopy.missing(copies, now).map { it.createdAt })
        assertEquals(emptyList<ModNote>(), NoteCopy.missing(copies, all))
        assertNull(NoteCopy.decode("{".toByteArray()))
    }
}
