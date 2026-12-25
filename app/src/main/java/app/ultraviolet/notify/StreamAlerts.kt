package app.ultraviolet.notify

import android.content.Context
import androidx.core.app.NotificationManagerCompat
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import app.ultraviolet.R
import app.ultraviolet.chat.ChatFilterRules
import app.ultraviolet.debug.DebugLog
import app.ultraviolet.storage.guardedDataStore
import app.ultraviolet.twitch.helix.Stream
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

private val Context.streamAlerts by guardedDataStore("stream_alerts")

/**
 * Category and title alerts: a notification when a followed or saved channel that is live plays one of the chosen
 * categories, or has one of the chosen words in its title or tags (e.g. "drops", "subathon"). Checked by
 * [LiveCheckWorker] with the go-live check (same interval and quiet hours), also for channels whose go-live bell is
 * off (so one can turn those off and only hear of what matters); Mute silences these too. A channel is announced
 * when it starts to match, again only after it stopped matching for a check. Own DataStore ("stream_alerts").
 */
@Singleton
class StreamAlerts @Inject constructor(
    @ApplicationContext private val context: Context,
    private val notifications: StreamNotifications,
) {
    /** One category or word per line, as typed. */
    data class Rules(val categories: String = "", val words: String = "") {
        val categoryList: List<String> get() = typedLines(categories)
        val wordList: List<String> get() = typedLines(words)
        val isEmpty: Boolean get() = categoryList.isEmpty() && wordList.isEmpty()
    }

    /** Why [stream] matches: the category or the word, as the user typed it. */
    data class Match(val stream: Stream, val category: String?, val word: String?) {
        /** What's remembered between checks: a new reason announces again. */
        val key: String get() = stream.userId + "|" + (category ?: ("w:" + word))
    }

    private val categoriesKey = stringPreferencesKey("categories")
    private val wordsKey = stringPreferencesKey("words")
    /** The matches of the last check ([Match.key]); absent before the first check. */
    private val matchedKey = stringSetPreferencesKey("matched")

    val rules: Flow<Rules> = context.streamAlerts.data.map { Rules(it[categoriesKey].orEmpty(), it[wordsKey].orEmpty()) }.distinctUntilChanged()

    suspend fun save(rules: Rules) = context.streamAlerts.edit {
        it[categoriesKey] = rules.categories
        it[wordsKey] = rules.words
        if (rules.isEmpty) it.remove(matchedKey)
    }

    /**
     * After a go-live check: [streams] are live now; [silent] (quiet hours, no permission) remembers matches without
     * showing them; [hidden] channels (Mute) are left out. The first check with rules only remembers.
     */
    suspend fun check(streams: List<Stream>, hidden: Set<String>, silent: Boolean) {
        val rules = rules.first()
        if (rules.isEmpty) return
        val matches = matches(streams.filter { it.userId !in hidden }, rules)
        val before = context.streamAlerts.data.first()[matchedKey]
        // One notification per channel: the first new reason.
        val fresh = if (before == null) emptyList() else matches.filter { it.key !in before }.distinctBy { it.stream.userId }
        val told = if (silent) emptyList() else fresh.take(MAX_SHOWN)
        // Before the matches are remembered: Android may stop the check while the pictures load, and the next one has to
        // find these new again.
        val pictures = notifications.pictures(told.map { it.stream })
        context.streamAlerts.edit { it[matchedKey] = matches.map { m -> m.key }.toSet() }
        if (before == null) return
        DebugLog.log("live-check", "Alerts: ${matches.size} matching, ${fresh.size} new" + if (silent) " (not shown)" else "")
        if (fresh.isEmpty() || silent) return
        ensureNotificationChannel(context, CHANNEL_ID, R.string.alerts_channel_name)
        val nm = NotificationManagerCompat.from(context)
        told.forEach { m ->
            val s = m.stream
            val title = if (m.category != null) context.getString(R.string.alerts_playing, s.userName, s.gameName)
            else context.getString(R.string.alerts_word, s.userName, m.word)
            // The channel's go-live notification's ID: this one replaces it (it says more).
            @Suppress("MissingPermission")
            nm.notify(s.userId.hashCode(), notifications.build(CHANNEL_ID, title, s, pictures[s.userId]).build())
        }
    }

    companion object {
        private const val CHANNEL_ID = "stream_alerts"
        private const val MAX_SHOWN = 5

        /**
         * Every reason each stream matches [rules]: its category (exactly, any case), a word in its title or tags.
         * Words are matched as chat filters are (ChatFilterRules.pattern): whole words, any case, `*` for any letters
         * (`drop*` matches "drops"), `/.../` a regular expression; so "art" doesn't match "Starting soon".
         */
        fun matches(streams: List<Stream>, rules: Rules): List<Match> {
            val categories = rules.categoryList
            val words = rules.wordList.mapNotNull { w -> ChatFilterRules.pattern(w)?.let { w to it } }
            return streams.flatMap { s ->
                categories.filter { it.equals(s.gameName, ignoreCase = true) }.map { Match(s, it, null) } +
                    words.filter { (_, p) -> p.containsMatchIn(s.title) || s.tags.any { p.containsMatchIn(it) } }
                        .map { (w, _) -> Match(s, null, w) }
            }
        }
    }
}
