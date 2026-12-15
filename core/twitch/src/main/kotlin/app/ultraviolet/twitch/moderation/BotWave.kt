package app.ultraviolet.twitch.moderation

/**
 * Finding a "bot wave": many accounts posting the same message within a short time (follow-bot ads, hate raids).
 *
 * Bots vary their copies slightly to get past Twitch's duplicate-message check, usually with invisible
 * characters, a different case, extra spaces or a trailing counter/punctuation; [normalize] removes those so
 * the copies compare equal.
 */
object BotWave {
    /** One chat message as the bot-wave search needs it. */
    data class Sample(
        val messageId: String,
        val userId: String,
        val login: String,
        val displayName: String,
        val text: String,
        val atMillis: Long,
        /** Broadcaster, moderators, VIPs, staff and the user themselves are never suggested. */
        val exempt: Boolean,
    )

    /** A user who sent the wave's message, with how often and when they did last. */
    data class Match(val userId: String, val login: String, val displayName: String, val count: Int, val lastAtMillis: Long)

    /**
     * Everyone who sent [target]'s message from [windowMillis] before it until now (so copies sent after it count
     * too), the target's sender included unless exempt; newest first.
     */
    fun find(samples: List<Sample>, target: Sample, windowMillis: Long = 60_000): List<Match> {
        val key = normalize(target.text)
        if (key.isEmpty()) return emptyList()
        val from = target.atMillis - windowMillis
        return samples.asSequence()
            .filter { it.atMillis >= from && !it.exempt && normalize(it.text) == key }
            .plus(if (target.exempt) emptySequence() else sequenceOf(target))
            .groupBy { it.userId }
            .map { (userId, list) ->
                val last = list.maxBy { it.atMillis }
                Match(userId, last.login, last.displayName, list.distinctBy { it.messageId }.size, last.atMillis)
            }
            .sortedByDescending { it.lastAtMillis }
    }

    /** Text reduced to what makes two bot copies "the same message". */
    fun normalize(text: String): String {
        val visible = buildString(text.length) {
            var i = 0
            while (i < text.length) {
                val cp = text.codePointAt(i)
                i += Character.charCount(cp)
                if (isInvisible(cp)) continue
                appendCodePoint(cp)
            }
        }
        val base = visible.lowercase().replace(WHITESPACE, " ").trim()
        val stripped = base
            .trimEnd { !it.isLetterOrDigit() || it.isWhitespace() }
            .replace(TRAILING_COUNTER, "")
            .trim()
        // A message of only emoji/punctuation would strip to nothing; compare those as they are.
        return stripped.ifEmpty { base }
    }

    /**
     * Zero-width and format characters, variation selectors and tag characters (U+E0000 block, used by chat
     * clients to dodge the duplicate-message check), plus the Braille blank some bots use.
     */
    private fun isInvisible(cp: Int): Boolean =
        Character.getType(cp) == Character.FORMAT.toInt() ||
            cp in 0xFE00..0xFE0F || cp in 0xE0000..0xE007F || cp == 0x034F || cp == 0x2800 ||
            cp == 0x115F || cp == 0x1160 || cp == 0x3164 || cp == 0xFFA0

    private val WHITESPACE = Regex("\\s+")
    /** "join now 12", "join now #3": a counter bots append to make each copy unique. */
    private val TRAILING_COUNTER = Regex("\\s+#?\\d{1,4}$")
}
