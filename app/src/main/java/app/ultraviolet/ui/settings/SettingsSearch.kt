package app.ultraviolet.ui.settings

import app.ultraviolet.R
import java.text.Normalizer

/** A [SearchEntry] in the app's language. */
internal data class SettingText(val name: String, val summary: String? = null, val of: String? = null) {
    /** As the results show it: "Message times: With the date", or just the name. */
    val title: String get() = if (of != null) "$of: $name" else name
}

/** The search on Settings' main list: which pages show a text, found by any part of it (case and accents ignored). */
internal object SettingsSearch {
    /** Each page's texts in the app's language ([text] resolves a string resource): the page itself first, then its settings. */
    fun texts(text: (Int) -> String): Map<SettingsPage, List<SettingText>> = SettingsPage.entries.associateWith { p ->
        fun shown(id: Int?): String? = id?.let { clean(text(it)) }?.ifBlank { null }
        (listOf(SearchEntry(p.title, p.summary)) + SettingsSearchIndex.PAGES[p].orEmpty())
            .mapNotNull { e -> shown(e.name)?.let { SettingText(it, shown(e.summary), shown(e.of)) } }
            .distinct()
    }

    /** Placeholders and markup out of a string resource's text. Pure. */
    fun clean(s: String): String = s.replace(PLACEHOLDER, "…").replace(SPACES, " ").trim()

    /**
     * Texts containing [query]: where a word of the name starts with it first ("date": "Date format" before "Updates"),
     * then anywhere in the name, then in the summary; a page before its settings; at most [limit]. A choice is found by
     * its own name only, not by its setting's, which is a result itself. Pure.
     */
    fun find(query: String, texts: Map<SettingsPage, List<SettingText>>, limit: Int = 50): List<Pair<SettingsPage, SettingText>> {
        val q = fold(query.trim())
        if (q.isEmpty()) return emptyList()
        val wordStart = Regex("""(?<![\p{L}\p{N}])""" + Regex.escape(q))
        class Hit(val page: SettingsPage, val text: SettingText, val index: Int) {
            val name = fold(text.name)
            val summary = fold(text.summary.orEmpty())
            val rank = when {
                wordStart.containsMatchIn(name) -> 0
                q in name -> 1
                wordStart.containsMatchIn(summary) -> 2
                q in summary -> 3
                else -> null
            }
        }
        return texts.flatMap { (page, list) -> list.mapIndexed { i, t -> Hit(page, t, i) } }
            .filter { it.rank != null }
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
