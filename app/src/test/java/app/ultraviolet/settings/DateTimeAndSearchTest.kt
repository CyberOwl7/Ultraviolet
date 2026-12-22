package app.ultraviolet.settings

import app.ultraviolet.emotes.emoteQueryAt
import app.ultraviolet.ui.channel.mentionQueryAt
import app.ultraviolet.ui.settings.SettingsPage
import app.ultraviolet.ui.settings.SettingsSearch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DateTimeAndSearchTest {
    @Test fun `time and date patterns follow the choice`() {
        assertEquals("HH:mm:ss", AppDateTime.timePattern(h24 = true, seconds = true))
        assertEquals("h:mm a", AppDateTime.timePattern(h24 = false, seconds = false))
        assertEquals("yyyy-MM-dd", AppDateTime.datePattern(DateOrder.Iso))
        assertNull(AppDateTime.datePattern(DateOrder.System))
        assertEquals("MM/dd", AppDateTime.shortDatePattern(DateOrder.MonthDayYear))
    }

    @Test fun `settings search finds any part, accents and case ignored, page names first`() {
        val texts = mapOf(
            SettingsPage.Chat to listOf("Chat", "Timestamps", "Show emotes from 7TV"),
            SettingsPage.Player to listOf("Player", "Back opens picture-in-picture"),
            SettingsPage.Appearance to listOf("Appearance", "Thème"),
        )
        assertEquals(listOf(SettingsPage.Player to "Back opens picture-in-picture"), SettingsSearch.find("PICTURE", texts))
        assertEquals(SettingsPage.Appearance, SettingsSearch.find("theme", texts).single().first)
        assertEquals(SettingsPage.Chat to "Chat", SettingsSearch.find("cha", texts).first())
        assertTrue(SettingsSearch.find(" ", texts).isEmpty())
        assertEquals("Up to … points", SettingsSearch.clean("Up to %1\$s points"))
        // A summary goes with its setting's name; a match in a name comes before one in a summary.
        val named = mapOf(SettingsPage.Playback to listOf("Playback", "Block ads\nWithout a proxy", "Third-party proxy\nFor playlists"))
        assertEquals(listOf("Third-party proxy\nFor playlists", "Block ads\nWithout a proxy"), SettingsSearch.find("proxy", named).map { it.second })
        // The start of a word comes before the middle of one, also in a page's name.
        val dates = mapOf(SettingsPage.Updates to listOf("Updates\nNew versions"), SettingsPage.Appearance to listOf("Appearance", "Date format\nOrder of the day"))
        assertEquals(listOf(SettingsPage.Appearance, SettingsPage.Updates), SettingsSearch.find("date", dates).map { it.first })
    }

    @Test fun `suggestions without a prefix only when asked`() {
        assertEquals("ka", mentionQueryAt("hi ka", 5, plainWords = true)?.prefix)
        assertNull(mentionQueryAt("hi ka", 5, plainWords = false))
        assertEquals("ka", mentionQueryAt("hi @ka", 6, plainWords = false)?.prefix)
        assertNull(mentionQueryAt("/ban", 4, plainWords = true))
        assertNull(mentionQueryAt(":Kap", 4, plainWords = true))
        assertNull(emoteQueryAt("hi Kap", 6, plainWords = false))
        assertEquals("Kap", emoteQueryAt("hi :Kap", 7, plainWords = false)?.prefix)
        assertEquals("Kap", emoteQueryAt("hi Kap", 6)?.prefix)
    }
}
