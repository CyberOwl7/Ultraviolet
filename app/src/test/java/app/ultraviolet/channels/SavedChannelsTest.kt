package app.ultraviolet.channels

import org.junit.Assert.assertEquals
import org.junit.Test

class SavedChannelsTest {
    @Test fun `channel names from pasted text`() {
        assertEquals(
            listOf("shroud", "pokimane", "some_one", "xqc"),
            SavedChannels.parseLogins("Shroud, pokimane\nhttps://www.twitch.tv/some_one/ @xQc  shroud  a! no"),
        )
    }
}
