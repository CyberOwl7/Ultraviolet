package app.ultraviolet.settings

import app.ultraviolet.emotes.emoteQueryAt
import app.ultraviolet.ui.channel.mentionQueryAt
import app.ultraviolet.ui.settings.SettingsPage
import app.ultraviolet.ui.settings.SettingText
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
        fun named(vararg names: String) = names.map { SettingText(it) }
        val texts = mapOf(
            SettingsPage.Chat to named("Chat", "Timestamps", "Show emotes from 7TV"),
            SettingsPage.Player to named("Player", "Back opens picture-in-picture"),
            SettingsPage.Appearance to named("Appearance", "Thème"),
        )
        assertEquals(listOf(SettingsPage.Player to SettingText("Back opens picture-in-picture")), SettingsSearch.find("PICTURE", texts))
        assertEquals(SettingsPage.Appearance, SettingsSearch.find("theme", texts).single().first)
        assertEquals(SettingsPage.Chat to SettingText("Chat"), SettingsSearch.find("cha", texts).first())
        assertTrue(SettingsSearch.find(" ", texts).isEmpty())
        assertEquals("Up to … points", SettingsSearch.clean("Up to %1\$s points"))
    }

    @Test fun `settings search puts names before summaries and starts of words before the middle`() {
        val texts = mapOf(
            SettingsPage.Playback to listOf(SettingText("Playback"), SettingText("Block ads", "Without a proxy"), SettingText("Third-party proxy", "For playlists")),
            SettingsPage.Updates to listOf(SettingText("Updates", "New versions")),
            SettingsPage.Appearance to listOf(SettingText("Appearance"), SettingText("Date format", "Order of the day")),
        )
        assertEquals(listOf("Third-party proxy", "Block ads"), SettingsSearch.find("proxy", texts).map { it.second.name })
        assertEquals(listOf(SettingsPage.Appearance, SettingsPage.Updates), SettingsSearch.find("date", texts).map { it.first })
    }

    @Test fun `settings search finds a choice by its own name and shows its setting`() {
        val texts = mapOf(SettingsPage.Chat to listOf(SettingText("Chat"), SettingText("Message times"), SettingText("With the date", of = "Message times")))
        assertEquals("Message times: With the date", SettingsSearch.find("date", texts).single().second.title)
        assertEquals("Message times", SettingsSearch.find("times", texts).single().second.title)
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
