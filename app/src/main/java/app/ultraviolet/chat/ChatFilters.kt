package app.ultraviolet.chat

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import app.ultraviolet.twitch.chat.ChatMessage
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The user's own chat highlights and filters (Settings › Chat › Highlights and filters), one entry per line:
 * - [highlightWords]: messages with any of these words or phrases get the mention highlight;
 * - [highlightUsers]: messages from these chatters get it too;
 * - [hideWords]: messages with any of these are left out of chat;
 * - [hideUsers]: messages from these chatters are left out (bots, say), without blocking them on Twitch.
 * Words match whole words, ignoring case; `*` stands for any letters (`gg*` matches "ggs" and "ggwp"). An entry
 * written `/like this/` is a regular expression (not one that could take forever on a message, see [slow]). Pure apart from [ChatFilterSettings]; unit-tested.
 */
data class ChatFilterRules(
    val highlightWords: List<String> = emptyList(),
    val highlightUsers: Set<String> = emptySet(),
    val hideWords: List<String> = emptyList(),
    val hideUsers: Set<String> = emptySet(),
) {
    private val highlightPatterns: List<Regex> by lazy { highlightWords.mapNotNull(::pattern) }
    private val hidePatterns: List<Regex> by lazy { hideWords.mapNotNull(::pattern) }

    /** [m] gets the highlight. */
    fun highlights(m: ChatMessage): Boolean =
        m.login.lowercase() in highlightUsers || highlightPatterns.any { it.containsMatchIn(m.text) }

    /** [m] is left out of chat. */
    fun hides(m: ChatMessage): Boolean =
        m.login.lowercase() in hideUsers || hidePatterns.any { it.containsMatchIn(m.text) }

    companion object {
        val NONE = ChatFilterRules()

        /** The lines of a settings text box: trimmed, no blanks, no duplicates. */
        fun lines(text: String): List<String> = text.lines().map { it.trim() }.filter { it.isNotEmpty() }.distinct()

        /** Chatter names: lower case, without "@". */
        fun users(text: String): Set<String> = lines(text).map { it.removePrefix("@").lowercase() }.toSet()

        /** The regular expression for one entry; null when a `/.../` entry doesn't compile or is too [slow]. */
        fun pattern(entry: String): Regex? {
            if (entry.length > 2 && entry.startsWith("/") && entry.endsWith("/")) {
                val body = entry.substring(1, entry.length - 1)
                return if (slow(body)) null else runCatching { Regex(body, RegexOption.IGNORE_CASE) }.getOrNull()
            }
            // Only wildcards ("*"): it would match every message, hiding all of chat. Left out.
            if (entry.all { it == '*' }) return null
            val body = entry.split('*').joinToString("\\w*") { Regex.escape(it) }
            // Whole words: not inside a longer word (lookarounds, as an entry may start or end with a symbol).
            return Regex("(?<![\\w])$body(?![\\w])", RegexOption.IGNORE_CASE)
        }

        /**
         * Whether [regex] repeats a group that repeats something itself, such as `(a+)+` or `(\w+\s?)*`: on a message
         * that nearly matches it tries every way to split it up, which takes longer than the app may stand still
         * (and a match can't be stopped once it runs). Also more than three open-ended repeats of "anything".
         */
        fun slow(regex: String): Boolean {
            val open = ArrayDeque<Boolean>() // for each group still open: whether it repeats something inside
            var i = 0
            var inside = false // the group being read repeats something
            var anything = 0
            while (i < regex.length) {
                var closed = false // a group ended here that repeats something inside
                when (regex[i]) {
                    '\\' -> i += if (i + 1 < regex.length) 2 else 1
                    '[' -> {
                        i++
                        if (i < regex.length && regex[i] == '^') i++
                        if (i < regex.length && regex[i] == ']') i++
                        while (i < regex.length && regex[i] != ']') i += if (regex[i] == '\\') 2 else 1
                        i++
                    }
                    '(' -> {
                        open.addLast(inside)
                        inside = false
                        i++
                        if (i < regex.length && regex[i] == '?') i++ // (?: and the like: no repeat
                        continue
                    }
                    ')' -> {
                        closed = inside
                        inside = (open.removeLastOrNull() ?: false) || inside
                        i++
                    }
                    '.' -> {
                        i++
                        if (repeats(regex, i) && ++anything > 3) return true
                    }
                    else -> i++
                }
                if (repeats(regex, i)) {
                    if (closed) return true
                    inside = true
                    i = if (regex[i] == '{') regex.indexOf('}', i) + 1 else i + 1
                    if (i < regex.length && (regex[i] == '?' || regex[i] == '+')) i++ // lazy or possessive
                }
            }
            return false
        }

        /** An open-ended repeat stands at [at]: `*`, `+` or `{2,}`; or one of ten times or more. */
        private fun repeats(regex: String, at: Int): Boolean = when (regex.getOrNull(at)) {
            '*', '+' -> true
            '{' -> COUNTED.matchAt(regex, at)?.let { m ->
                val most = m.groupValues[2].ifEmpty { if (m.value.contains(',')) null else m.groupValues[1] }
                (most?.toIntOrNull() ?: Int.MAX_VALUE) >= 10
            } ?: false
            else -> false
        }

        private val COUNTED = Regex("\\{(\\d+)(?:,(\\d*))?\\}")
    }
}

private val Context.chatFilters by preferencesDataStore("chat_filters")

/** Where [ChatFilterRules] are kept: their own DataStore, the text boxes as typed. */
@Singleton
class ChatFilterSettings @Inject constructor(@ApplicationContext private val context: Context) {
    data class Texts(val highlightWords: String = "", val highlightUsers: String = "", val hideWords: String = "", val hideUsers: String = "") {
        fun rules() = ChatFilterRules(
            highlightWords = ChatFilterRules.lines(highlightWords),
            highlightUsers = ChatFilterRules.users(highlightUsers),
            hideWords = ChatFilterRules.lines(hideWords),
            hideUsers = ChatFilterRules.users(hideUsers),
        )
    }

    private val highlightWordsKey = stringPreferencesKey("highlight_words")
    private val highlightUsersKey = stringPreferencesKey("highlight_users")
    private val hideWordsKey = stringPreferencesKey("hide_words")
    private val hideUsersKey = stringPreferencesKey("hide_users")

    val texts: Flow<Texts> = context.chatFilters.data.map { p ->
        Texts(p[highlightWordsKey].orEmpty(), p[highlightUsersKey].orEmpty(), p[hideWordsKey].orEmpty(), p[hideUsersKey].orEmpty())
    }.distinctUntilChanged()

    val rules: Flow<ChatFilterRules> = texts.map { it.rules() }.distinctUntilChanged()

    suspend fun save(t: Texts) {
        context.chatFilters.edit {
            it[highlightWordsKey] = t.highlightWords
            it[highlightUsersKey] = t.highlightUsers
            it[hideWordsKey] = t.hideWords
            it[hideUsersKey] = t.hideUsers
        }
    }
}
