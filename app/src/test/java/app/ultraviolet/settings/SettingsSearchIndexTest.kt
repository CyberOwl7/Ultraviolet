package app.ultraviolet.settings

import app.ultraviolet.R
import app.ultraviolet.ui.settings.SettingsSearch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** The search on Settings' main list finds only what SettingsSearchIndex names: every row of a page has to be in it. */
class SettingsSearchIndexTest {
    private val sources = File("src/main/java/app/ultraviolet")

    /** Files that use Settings' rows outside its pages. */
    private val elsewhere = setOf("DropsWindow.kt", "WatchStatsDialog.kt", "WatchStreaksDialog.kt", "TwitchCheckScreen.kt")

    /** On the main list itself, in plain sight. */
    private val onTheMainList = setOf("nav_debug", "check_title", "accounts_title")

    private val row = Regex("""\b(?:SwitchRow|PickRow|ChoiceRow|ChoiceMenuRow|Label|LinkRow|Heading)\(\s*(?:title = )?(?:stringResource\()?R\.string\.(\w+)""")
    private val string = Regex("""R\.string\.(\w+)""")

    @Test fun `every settings row can be searched for`() {
        val rows = sources.walk().filter { it.extension == "kt" && it.name !in elsewhere }
            .flatMap { f -> row.findAll(f.readText()).map { it.groupValues[1] } }.toSet()
        assertTrue("no rows found in ${sources.absolutePath}", rows.size > 50)
        val indexed = listOf("SettingsSearchIndex.kt", "SettingsPages.kt")
            .flatMap { f -> string.findAll(File(sources, "ui/settings/$f").readText()).map { it.groupValues[1] } }.toSet()
        assertEquals("missing in SettingsSearchIndex", emptySet<String>(), rows - indexed - onTheMainList)
    }

    @Test fun `a hidden setting isn't found`() {
        val names = { hidden: Set<Int> -> SettingsSearch.texts(hidden) { "text $it" }.values.flatten().map { it.name } }
        val shouts = "text ${R.string.shouts_setting}"
        assertTrue(shouts in names(emptySet()))
        assertFalse(shouts in names(setOf(R.string.shouts_setting)))
    }
}
