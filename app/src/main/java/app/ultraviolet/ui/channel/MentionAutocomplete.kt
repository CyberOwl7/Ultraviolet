package app.ultraviolet.ui.channel

import app.ultraviolet.emotes.wordAt
import app.ultraviolet.twitch.chat.ChatMessage
import app.ultraviolet.twitch.emotes.EmoteMatch

/** Someone seen chatting in this channel: for @ suggestions in the chat box. [lastSeen]: their latest message. */
data class Chatter(val login: String, val displayName: String, val lastSeen: Long, val userId: String = "") {
    /** What a mention writes: the display name when it's just the login in other case, else the login (a localized name isn't a mention). */
    val mention: String get() = if (displayName.equals(login, ignoreCase = true)) displayName else login
}

/**
 * The "@name" being typed: [start] (the "@") until [end] in the text, matched by [prefix] (may be empty). [asked]: typed
 * after an "@", so a person is meant (looser matches are suggested too).
 */
data class MentionQuery(val start: Int, val end: Int, val prefix: String, val asked: Boolean = true)

/**
 * The mention being typed at [cursor]: a word starting with "@" (just "@" too, which lists the latest chatters), or,
 * with [plainWords] (Settings › Chat › "Suggest without @ or :"), any word of two letters or more that isn't a
 * command ("/") or an emote search (":").
 */
fun mentionQueryAt(text: String, cursor: Int, plainWords: Boolean = false): MentionQuery? {
    val (start, end, typed) = wordAt(text, cursor) ?: return null
    val prefix = when {
        typed.startsWith('@') -> typed.drop(1).takeIf { '@' !in it }
        plainWords && typed.length >= 2 && typed[0].isLetterOrDigit() -> typed
        else -> null
    } ?: return null
    return MentionQuery(start, end, prefix, asked = typed.startsWith('@'))
}

/**
 * Chatters whose login or display name starts with [prefix] (any case), latest to chat first. [loose] (typed after "@"):
 * then those with a word in it starting so, that fit but for the numbers ("darksam" for dark2sam), or have it anywhere;
 * and if there are none at all, those that fit but for a typo (see [EmoteMatch]). Empty when the only match is the name
 * already typed out, so a finished mention doesn't keep a row of one open.
 */
fun suggestMentions(prefix: String, chatters: Collection<Chatter>, limit: Int = 20, loose: Boolean = false): List<Chatter> {
    fun tier(c: Chatter): Int? = when {
        prefix.isEmpty() || c.login.startsWith(prefix, ignoreCase = true) || c.displayName.startsWith(prefix, ignoreCase = true) -> 1
        !loose -> null
        else -> listOfNotNull(EmoteMatch.of(c.displayName, prefix)?.tier, EmoteMatch.of(c.login, prefix)?.tier).minOrNull()
    }
    val found = chatters.mapNotNull { c -> tier(c)?.let { c to it } }
        .ifEmpty { if (loose) chatters.filter { EmoteMatch.typo(it.login, prefix) != null }.map { it to EmoteMatch.TYPO } else emptyList() }
    val matches = found.sortedWith(compareBy<Pair<Chatter, Int>> { it.second }.thenByDescending { it.first.lastSeen }).take(limit).map { it.first }
    return if (matches.size == 1 && matches[0].mention.equals(prefix, ignoreCase = true)) emptyList() else matches
}

/**
 * Who has chatted in the channel since it was opened, plus the earlier messages loaded above the chat (this phone's
 * log or a chat logger, so often since the stream started): Twitch has no list of chatters for viewers (its chatters
 * API is for moderators). Kept separately from the chat lines, which are trimmed to the latest few hundred. Main
 * thread only, like the lines. [keep] (the channel's own login) is never dropped to make room.
 */
class ChatterList(private val max: Int = 3_000, private val keep: String? = null) {
    private val byLogin = HashMap<String, Chatter>()

    val all: Collection<Chatter> get() = byLogin.values

    fun seen(message: ChatMessage, now: Long = System.currentTimeMillis()) =
        seen(message.login, message.displayName, message.timestampMillis ?: now, message.userId)

    fun seen(login: String, displayName: String, at: Long, userId: String = "") {
        if (login.isBlank()) return
        val key = login.lowercase()
        val old = byLogin[key]
        if (old == null || at >= old.lastSeen) byLogin[key] = Chatter(key, displayName.ifBlank { key }, at, userId.ifBlank { old?.userId.orEmpty() })
        if (byLogin.size > max) {
            // Rare: forget the least recent fifth at once.
            byLogin.values.filter { it.login != keep }.sortedBy { it.lastSeen }.take(max / 5).forEach { byLogin.remove(it.login) }
        }
    }
}
