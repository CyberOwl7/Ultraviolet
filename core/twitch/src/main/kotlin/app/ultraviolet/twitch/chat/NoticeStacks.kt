package app.ultraviolet.twitch.chat

import java.time.Instant

/** The words of rows that join into one: "A followed", then "A, B and 3 more followed" ([NoticeInfo.STACK]). */
object NoticeStacks {
    const val FOLLOW = "follow"
    const val BAN = "ban"
    private const val TIMEOUT = "timeout:"

    fun text(stack: String, names: List<String>): String {
        val were = if (names.size == 1) "was" else "were"
        return who(names) + " " + when {
            stack == FOLLOW -> "followed"
            stack == BAN -> "$were banned"
            else -> "$were timed out for " + durationText(stack.removePrefix(TIMEOUT).toIntOrNull() ?: 0)
        }
    }

    /** The row for a user whose messages were removed, when it says why. */
    fun of(e: ChatEvent.UserCleared, channelId: String, atMillis: Long): ChatEvent.Notice? {
        val stack = if (e.banned) BAN else e.seconds?.let { TIMEOUT + it }
        if (stack == null || e.name.isBlank()) return null
        val at = Instant.ofEpochMilli(atMillis).toString()
        return ChatEvent.Notice(
            id = "removed-${e.userId}-$at",
            kind = "moderation",
            text = text(stack, listOf(e.name)),
            userMessage = null,
            info = NoticeInfo(
                NoticeCategory.MODERATION, channelId = channelId, userId = e.userId, login = e.name, displayName = e.name,
                timestamp = at, params = mapOf(NoticeInfo.STACK to stack),
            ),
        )
    }

    private fun who(names: List<String>): String = when (names.size) {
        0 -> "Someone"
        1 -> names[0]
        2 -> "${names[0]} and ${names[1]}"
        3 -> "${names[0]}, ${names[1]} and ${names[2]}"
        else -> "${names[0]}, ${names[1]} and ${names.size - 2} more"
    }
}

/** 90 is "1 min 30 s", 604800 "7 days": the two largest units. */
fun durationText(seconds: Int): String {
    val parts = listOf(
        seconds / 86_400 to if (seconds / 86_400 == 1) "day" else "days",
        seconds / 3_600 % 24 to "h",
        seconds / 60 % 60 to "min",
        seconds % 60 to "s",
    ).dropWhile { it.first == 0 }.take(2).filter { it.first > 0 }
    return if (parts.isEmpty()) "0 s" else parts.joinToString(" ") { "${it.first} ${it.second}" }
}
