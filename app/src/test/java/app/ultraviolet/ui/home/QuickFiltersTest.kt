package app.ultraviolet.ui.home

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class QuickFiltersTest {
    @Test fun `defaults until the user changes the list, then their order`() {
        assertEquals(QuickFilters.DEFAULTS, QuickFilters.parse(null))
        assertEquals(listOf("English", "Speedrun"), QuickFilters.parse("English\nSpeedrun\nspeedrun\n"))
        assertEquals(emptyList<String>(), QuickFilters.parse(""))
        val list = listOf("English", "Cozy")
        assertEquals(list, QuickFilters.parse(QuickFilters.encode(list)))
    }

    @Test fun `tags are cleaned like Twitch's and never doubled`() {
        assertEquals("FirstPlaythrough", QuickFilters.clean(" #First Playthrough "))
        assertNull(QuickFilters.clean(" # "))
        assertEquals(listOf("English", "Vtuber"), QuickFilters.add(listOf("English"), "vtuber".replaceFirstChar { it.uppercase() }))
        assertEquals(listOf("English"), QuickFilters.add(listOf("English"), "english"))
        assertEquals(listOf("English"), QuickFilters.add(listOf("English"), "!!"))
        assertEquals(listOf("Speedrun"), QuickFilters.remove(listOf("English", "Speedrun"), "ENGLISH"))
        val full = (1..QuickFilters.MAX).map { "t$it" }
        assertEquals(full, QuickFilters.add(full, "more"))
    }
}
