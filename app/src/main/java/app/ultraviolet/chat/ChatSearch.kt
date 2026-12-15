package app.ultraviolet.chat

import app.ultraviolet.twitch.chat.ChatMessage

/**
 * Searching a channel's chat on the phone (the channel menu's "Search chat"). A query is words that must all be in a
 * message (any order, ignoring case), plus optional `from:name` to keep one chatter's messages. Pure; unit-tested.
 */
data class ChatQuery(val words: List<String>, val from: String?) {
    val isEmpty: Boolean get() = words.isEmpty() && from == null

    fun matches(m: ChatMessage): Boolean {
        if (from != null && !m.login.equals(from, ignoreCase = true) && !m.displayName.equals(from, ignoreCase = true)) return false
        return words.all { m.text.contains(it, ignoreCase = true) }
    }

    companion object {
        fun parse(text: String): ChatQuery {
            var from: String? = null
            val words = mutableListOf<String>()
            text.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }.forEach { w ->
                if (w.startsWith("from:", ignoreCase = true) && w.length > 5) from = w.substring(5).removePrefix("@")
                else words += w
            }
            return ChatQuery(words, from)
        }

        /** [messages] (oldest first) that match, newest first, at most [limit]. */
        fun search(messages: List<ChatMessage>, query: ChatQuery, limit: Int = 300): List<ChatMessage> {
            if (query.isEmpty) return emptyList()
            return messages.asReversed().asSequence().filter(query::matches).distinctBy { it.id }.take(limit).toList()
        }
    }
}
