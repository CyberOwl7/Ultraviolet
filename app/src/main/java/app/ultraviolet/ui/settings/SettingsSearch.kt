package app.ultraviolet.ui.settings

import app.ultraviolet.R
import java.text.Normalizer

/** The search on Settings' main list: which pages show a text, found by any part of it (case and accents ignored). */
internal object SettingsSearch {
    /** Settings added after the index was generated, by page. */
    private val EXTRA: Map<SettingsPage, IntArray> = mapOf(
        SettingsPage.Appearance to intArrayOf(
            R.string.datetime_time, R.string.datetime_time_summary, R.string.datetime_date, R.string.datetime_24h, R.string.datetime_12h,
        ),
        SettingsPage.Scripts to intArrayOf(
            R.string.scripts_rules, R.string.scripts_sources, R.string.scripts_sources_hint, R.string.scripts_explain, R.string.scripts_update,
        ),
    )

    /** Each page's texts in the app's language ([text] resolves a string resource): its name, summary and settings. */
    fun texts(text: (Int) -> String): Map<SettingsPage, List<String>> = SettingsPage.entries.associateWith { p ->
        val ids = listOf(p.title, p.summary) + (SettingsSearchIndex.PAGES[p] ?: IntArray(0)).toList() + (EXTRA[p] ?: IntArray(0)).toList()
        ids.map { clean(text(it)) }.filter { it.isNotBlank() }.distinct()
    }

    /** Placeholders and markup out of a string resource's text. Pure. */
    fun clean(s: String): String = s.replace(PLACEHOLDER, "…").replace(SPACES, " ").trim()

    /** Texts containing [query], the pages' own names first, at most [limit]. Pure. */
    fun find(query: String, texts: Map<SettingsPage, List<String>>, limit: Int = 50): List<Pair<SettingsPage, String>> {
        val q = fold(query.trim())
        if (q.isEmpty()) return emptyList()
        class Hit(val page: SettingsPage, val text: String, val index: Int, val folded: String)
        return texts.flatMap { (page, list) -> list.mapIndexed { i, t -> Hit(page, t, i, fold(t)) } }
            .filter { it.folded.contains(q) }
            .sortedWith(compareBy({ it.index > 0 }, { !it.folded.startsWith(q) }, { it.text.length }))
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
