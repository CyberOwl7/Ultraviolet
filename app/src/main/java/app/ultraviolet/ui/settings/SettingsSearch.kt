package app.ultraviolet.ui.settings

import java.text.Normalizer

/** A [SearchEntry] in the app's language. */
internal data class SearchText(val name: String, val summary: String? = null, val of: String? = null) {
    /** As the results show it: "Message times: With the date", or just the name. */
    val title: String get() = if (of != null) "$of: $name" else name

    // Folded once: the search goes through all of them for every letter typed.
    val foldedName by lazy { SettingsSearch.fold(name) }
    val foldedSummary by lazy { SettingsSearch.fold(summary.orEmpty()) }
}

/** The search on Settings' main list: which pages show a text, found by any part of it (case and accents ignored). */
internal object SettingsSearch {
    /**
     * Each page's texts in the app's language ([text] resolves a string resource): the page itself first, then its
     * settings, without the ones named in [hidden].
     */
    fun texts(hidden: Set<Int> = emptySet(), text: (Int) -> String): Map<SettingsPage, List<SearchText>> = SettingsPage.entries.associateWith { p ->
        fun shown(id: Int?): String? = id?.let { clean(text(it)) }?.ifBlank { null }
        (listOf(SearchEntry(p.title, p.summary)) + SettingsSearchIndex.PAGES[p].orEmpty().filter { it.name !in hidden })
            .mapNotNull { e -> shown(e.name)?.let { SearchText(it, shown(e.summary), shown(e.of)) } }
            .distinct()
    }

    /** Placeholders and markup out of a string resource's text. Pure. */
    fun clean(s: String): String = s.replace(PLACEHOLDER, "…").replace(SPACES, " ").trim()

    /**
     * Texts containing [query]: where a word of the name starts with it first ("date": "Date format" before "Updates"),
     * then anywhere in the name, then in the summary; a page before its settings; at most [limit]. A choice is found by
     * its own name only, not by its setting's, which is a result itself. Pure.
     */
    fun find(query: String, texts: Map<SettingsPage, List<SearchText>>, limit: Int = 50): List<Pair<SettingsPage, SearchText>> {
        val q = fold(query.trim())
        if (q.isEmpty()) return emptyList()
        val wordStart = Regex("""(?<![\p{L}\p{N}])""" + Regex.escape(q))
        class Hit(val page: SettingsPage, val text: SearchText, val index: Int) {
            val rank = when {
                wordStart.containsMatchIn(text.foldedName) -> 0
                q in text.foldedName -> 1
                wordStart.containsMatchIn(text.foldedSummary) -> 2
                q in text.foldedSummary -> 3
                else -> null
            }
        }
        return texts.flatMap { (page, list) -> list.mapIndexed { i, t -> Hit(page, t, i) } }
            .filter { it.rank != null }
            .sortedWith(compareBy({ it.rank }, { it.index > 0 }, { !it.text.foldedName.startsWith(q) }, { it.text.foldedName.length }))
            .map { it.page to it.text }
            .distinct()
            .take(limit)
    }

    /** Lower case, accents off. */
    fun fold(s: String): String =
        Normalizer.normalize(s.lowercase(), Normalizer.Form.NFD).replace(MARKS, "")

    private val PLACEHOLDER = Regex("""%\d+\$[sd]|%[sd]""")
    private val SPACES = Regex("""\s+""")
    private val MARKS = Regex("""\p{Mn}+""")
}
