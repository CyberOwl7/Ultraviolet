package app.ultraviolet.downloads

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ClipFileNameTest {
    @Test fun `channel and title`() =
        assertEquals("Shork - What a play!", ClipFiles.nameOf("Shork", "What a play!", "SlugOne"))

    @Test fun `what file names can't have is left out`() =
        assertEquals("Shork - 1 2 who won", ClipFiles.nameOf("Shork", " 1/2:\n who\u202E won?.. ", "SlugOne"))

    @Test fun `without a channel or title`() {
        assertEquals("Title", ClipFiles.nameOf("", "Title", "SlugOne"))
        assertEquals("SlugOne-x_1", ClipFiles.nameOf("", "???", "SlugOne-x_1"))
        assertEquals("clip", ClipFiles.nameOf("", "", ".."))
    }

    @Test fun `a long title is cut between characters`() {
        val name = ClipFiles.nameOf("a", "😀".repeat(140), "SlugOne")
        assertTrue(name.toByteArray().size in 170..180)
        assertTrue(name.endsWith("😀"))
    }
}
