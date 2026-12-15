package app.ultraviolet.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MeCommandTest {
    @Test fun `only the me command itself is read as one`() {
        assertEquals("waves hello", MeCommand.body("/me waves hello"))
        assertEquals("waves", MeCommand.body("  /ME   waves "))
        assertEquals("", MeCommand.body("/me"))
        assertNull(MeCommand.body("/meow"))
        assertNull(MeCommand.body("//me waves"))
        assertNull(MeCommand.body("hi /me"))
    }
}
