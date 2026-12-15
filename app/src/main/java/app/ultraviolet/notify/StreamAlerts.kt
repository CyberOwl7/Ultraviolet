package app.ultraviolet.notify

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.net.toUri
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import app.ultraviolet.MainActivity
import app.ultraviolet.R
import app.ultraviolet.chat.ChatFilterRules
import app.ultraviolet.channels.twitchChannelUrl
import app.ultraviolet.debug.DebugLog
import app.ultraviolet.twitch.helix.Stream
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

private val Context.streamAlerts by preferencesDataStore("stream_alerts")

/**
 * Category and title alerts: a notification when a followed or saved channel that is live plays one of the chosen
 * categories, or has one of the chosen words in its title or tags (e.g. "drops", "subathon"). Checked by
 * [LiveCheckWorker] with the go-live check (same interval and quiet hours), also for channels whose go-live bell is
 * off (so one can turn those off and only hear of what matters); Mute silences these too. A channel is announced
 * when it starts to match, again only after it stopped matching for a check. Own DataStore ("stream_alerts").
 */
@Singleton
class StreamAlerts @Inject constructor(@ApplicationContext private val context: Context) {
    /** One category or word per line, as typed. */
    data class Rules(val categories: String = "", val words: String = "") {
        val categoryList: List<String> get() = lines(categories)
        val wordList: List<String> get() = lines(words)
        val isEmpty: Boolean get() = categoryList.isEmpty() && wordList.isEmpty()

        private fun lines(text: String) = text.lines().map { it.trim() }.filter { it.isNotEmpty() }.distinctBy { it.lowercase() }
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
        context.streamAlerts.edit { it[matchedKey] = matches.map { m -> m.key }.toSet() }
        if (before == null) return
        // One notification per channel: the first new reason.
        val fresh = matches.filter { it.key !in before }.distinctBy { it.stream.userId }
        DebugLog.log("live-check", "Alerts: ${matches.size} matching, ${fresh.size} new" + if (silent) " (not shown)" else "")
        if (fresh.isEmpty() || silent) return
        ensureChannel()
        val nm = NotificationManagerCompat.from(context)
        fresh.take(MAX_SHOWN).forEach { m ->
            val s = m.stream
            val title = if (m.category != null) context.getString(R.string.alerts_playing, s.userName, s.gameName)
            else context.getString(R.string.alerts_word, s.userName, m.word)
            val text = listOf(s.gameName, s.title).filter { it.isNotBlank() }.joinToString(" · ")
            @Suppress("MissingPermission")
            nm.notify(
                // The channel's go-live notification's ID: this one replaces it (it says more).
                s.userId.hashCode(),
                NotificationCompat.Builder(context, CHANNEL_ID)
                    .setSmallIcon(R.drawable.ic_notification)
                    .setContentTitle(title)
                    .setContentText(text)
                    .setStyle(NotificationCompat.BigTextStyle().bigText(text))
                    .setContentIntent(openChannel(s.userLogin))
                    .setAutoCancel(true)
                    .build(),
            )
        }
    }

    private fun ensureChannel() {
        context.getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL_ID, context.getString(R.string.alerts_channel_name), NotificationManager.IMPORTANCE_DEFAULT),
        )
    }

    private fun openChannel(login: String): PendingIntent = PendingIntent.getActivity(
        context,
        login.hashCode(),
        Intent(Intent.ACTION_VIEW, twitchChannelUrl(login).toUri(), context, MainActivity::class.java),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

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
