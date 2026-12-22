package app.ultraviolet.ui.settings

import app.ultraviolet.R
import java.text.Normalizer

/** The search on Settings' main list: which pages show a text, found by any part of it (case and accents ignored). */
internal object SettingsSearch {
    /** Settings added after the index was generated, by page. */
    private val EXTRA: Map<SettingsPage, IntArray> = mapOf(
        SettingsPage.Appearance to intArrayOf(
            R.string.datetime_time, R.string.datetime_time_summary, R.string.datetime_date, R.string.datetime_24h, R.string.datetime_12h,
            R.string.appearance_pure_black, R.string.appearance_pure_black_summary, R.string.appearance_font_sans, R.string.appearance_font_cursive,
            R.string.nav_bar_labels, R.string.nav_bar_labels_summary,
        ),
        SettingsPage.Scripts to intArrayOf(
            R.string.scripts_rules, R.string.scripts_sources, R.string.scripts_sources_hint, R.string.scripts_explain, R.string.scripts_update,
            R.string.scripts_warning,
        ),
        SettingsPage.DataSaver to intArrayOf(R.string.data_cap_title, R.string.data_cap_summary, R.string.data_usage_title),
        SettingsPage.Chat to intArrayOf(
            R.string.settings_chat_filters_title, R.string.settings_chat_filters, R.string.settings_highlight_words,
            R.string.settings_highlight_users, R.string.settings_hide_words, R.string.settings_hide_users,
            R.string.settings_chat_text_size_title, R.string.emotes_7tv, R.string.emotes_bttv, R.string.emotes_ffz,
            R.string.chat_history_on_open_summary,
        ),
        SettingsPage.WatchStreak to intArrayOf(R.string.settings_lurk_list, R.string.settings_lurk_list_summary),
        SettingsPage.Notifications to intArrayOf(
            R.string.notify_favorites_summary, R.string.notify_favorites_break_quiet_summary, R.string.alerts_categories, R.string.alerts_words,
        ),
        SettingsPage.Updates to intArrayOf(R.string.update_token_summary),
        SettingsPage.Backup to intArrayOf(R.string.backup_title, R.string.backup_summary, R.string.backup_save, R.string.backup_restore),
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
