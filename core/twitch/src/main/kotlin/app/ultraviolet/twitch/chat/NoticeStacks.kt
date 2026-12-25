package app.ultraviolet.twitch.chat

import app.ultraviolet.twitch.text.CoreCount
import app.ultraviolet.twitch.text.CoreText
import java.time.Instant

/** The words of rows that join into one: "A followed", then "A, B and 3 more followed" ([NoticeInfo.STACK]). */
object NoticeStacks {
    const val FOLLOW = "follow"
    const val BAN = "ban"
    private const val TIMEOUT = "timeout:"

    fun text(stack: String, names: List<String>): String = when (stack) {
        FOLLOW -> CoreCount.FOLLOWED(names.size, who(names))
        BAN -> CoreCount.WERE_BANNED(names.size, who(names))
        else -> CoreCount.WERE_TIMED_OUT(names.size, who(names), durationText(stack.removePrefix(TIMEOUT).toIntOrNull() ?: 0))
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
        0 -> CoreText.SOMEONE()
        1 -> names[0]
        2 -> CoreText.TWO_NAMES(names[0], names[1])
        3 -> CoreText.THREE_NAMES(names[0], names[1], names[2])
        else -> CoreCount.MORE_NAMES(names.size - 2, names[0], names[1])
    }
}

/** 90 is "1 min 30 s", 604800 "7 days": the two largest units. */
fun durationText(seconds: Int): String {
    val parts = listOf<Pair<Int, (Int) -> String>>(
        seconds / 86_400 to { CoreCount.DAYS(it) },
        seconds / 3_600 % 24 to { CoreText.HOURS(it) },
        seconds / 60 % 60 to { CoreText.MINUTES(it) },
        seconds % 60 to { CoreText.SECONDS(it) },
    ).dropWhile { it.first == 0 }.take(2).filter { it.first > 0 }
    return if (parts.isEmpty()) CoreText.SECONDS(0) else parts.joinToString(" ") { (n, unit) -> unit(n) }
}
