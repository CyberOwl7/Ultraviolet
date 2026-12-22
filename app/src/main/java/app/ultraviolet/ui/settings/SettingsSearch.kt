package app.ultraviolet.ui.settings

import app.ultraviolet.R
import java.text.Normalizer

/** The search on Settings' main list: which pages show a text, found by any part of it (case and accents ignored). */
internal object SettingsSearch {
    /**
     * Each page's texts in the app's language ([text] resolves a string resource): the page itself first, then its
     * settings; a summary goes with its setting's name, on a second line.
     */
    fun texts(text: (Int) -> String): Map<SettingsPage, List<String>> = SettingsPage.entries.associateWith { p ->
        (listOf(SearchEntry(p.title, p.summary)) + SettingsSearchIndex.PAGES[p].orEmpty())
            .map { e -> listOfNotNull(e.name, e.summary).map { clean(text(it)) }.filter { it.isNotBlank() }.joinToString("\n") }
            .filter { it.isNotBlank() }
            .distinct()
    }

    /** Placeholders and markup out of a string resource's text. Pure. */
    fun clean(s: String): String = s.replace(PLACEHOLDER, "…").replace(SPACES, " ").trim()

    /**
     * Texts containing [query]: where a word of the name starts with it first ("date": "Date format" before "Updates"),
     * then anywhere in the name, then in the summary; a page before its settings; at most [limit]. Pure.
     */
    fun find(query: String, texts: Map<SettingsPage, List<String>>, limit: Int = 50): List<Pair<SettingsPage, String>> {
        val q = fold(query.trim())
        if (q.isEmpty()) return emptyList()
        val wordStart = Regex("""(?<![\p{L}\p{N}])""" + Regex.escape(q))
        class Hit(val page: SettingsPage, val text: String, val index: Int) {
            val name = fold(text.substringBefore('\n'))
            val rank = when {
                wordStart.containsMatchIn(name) -> 0
                q in name -> 1
                wordStart.containsMatchIn(fold(text)) -> 2
                else -> 3
            }
        }
        return texts.flatMap { (page, list) -> list.mapIndexed { i, t -> Hit(page, t, i) } }
            .filter { fold(it.text).contains(q) }
            .sortedWith(compareBy({ it.rank }, { it.index > 0 }, { !it.name.startsWith(q) }, { it.name.length }))
            .map { it.page to it.text }
            .distinct()
            .take(limit)
    }

    private fun fold(s: String): String =
        Normalizer.normalize(s.lowercase(), Normalizer.Form.NFD).replace(MARKS, "")

    private val PLACEHOLDER = Regex("""%\d+\$[sd]|%[sd]""")
    private val SPACES = Regex("""\s+""")
    private val MARKS = Regex("""\p{Mn}+""")
}
