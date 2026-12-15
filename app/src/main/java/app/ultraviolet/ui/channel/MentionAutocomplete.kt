package app.ultraviolet.ui.channel

import app.ultraviolet.emotes.wordAt
import app.ultraviolet.twitch.chat.ChatMessage

/** Someone seen chatting in this channel: for @ suggestions in the chat box. [lastSeen]: their latest message. */
data class Chatter(val login: String, val displayName: String, val lastSeen: Long, val userId: String = "") {
    /** What a mention writes: the display name when it's just the login in other case, else the login (a localized name isn't a mention). */
    val mention: String get() = if (displayName.equals(login, ignoreCase = true)) displayName else login
}

/** The "@name" being typed: [start] (the "@") until [end] in the text, matched by [prefix] (may be empty). */
data class MentionQuery(val start: Int, val end: Int, val prefix: String)

/**
 * The mention being typed at [cursor]: a word starting with "@" (just "@" too, which lists the latest chatters), or,
 * with [plainWords] (Settings › Chat › "Suggest without @ or :"), any word of two letters or more that isn't a
 * command ("/") or an emote search (":").
 */
fun mentionQueryAt(text: String, cursor: Int, plainWords: Boolean): MentionQuery? {
    val (start, end, typed) = wordAt(text, cursor) ?: return null
    if (!plainWords || typed.startsWith('@')) return mentionQueryAt(text, cursor)
    if (typed.length < 2 || typed[0] == '/' || typed[0] == ':' || !typed[0].isLetterOrDigit()) return null
    return MentionQuery(start, end, typed)
}

/** The mention being typed at [cursor]: a word starting with "@" (just "@" too, which lists the latest chatters). */
fun mentionQueryAt(text: String, cursor: Int): MentionQuery? {
    val (start, end, typed) = wordAt(text, cursor) ?: return null
    if (!typed.startsWith('@') || typed.drop(1).contains('@')) return null
    return MentionQuery(start, end, typed.drop(1))
}

/**
 * Chatters whose login or display name starts with [prefix] (any case), latest to chat first. Empty when the only
 * match is the name already typed out, so a finished mention doesn't keep a row of one open.
 */
fun suggestMentions(prefix: String, chatters: Collection<Chatter>, limit: Int = 20): List<Chatter> {
    val matches = chatters.asSequence()
        .filter { prefix.isEmpty() || it.login.startsWith(prefix, ignoreCase = true) || it.displayName.startsWith(prefix, ignoreCase = true) }
        .sortedByDescending { it.lastSeen }
        .take(limit)
        .toList()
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
