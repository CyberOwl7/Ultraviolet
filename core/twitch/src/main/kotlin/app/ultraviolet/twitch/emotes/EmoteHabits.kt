package app.ultraviolet.twitch.emotes

import app.ultraviolet.twitch.chat.ChatMessage
import app.ultraviolet.twitch.chat.Fragment
import kotlin.math.exp
import kotlin.math.ln

/**
 * What the user does with emotes ([usage]) and how often this chat used each lately ([chat], by [Emote.key], see
 * [ChatEmoteWindow]), as one number per emote for ranking suggestions.
 */
class EmoteHabits(val usage: EmoteUsage, val chat: Map<String, Int> = emptyMap()) {
    private val favorites = usage.favorites.toHashSet()
    private val recent = HashMap<String, Int>().apply { usage.recent.take(RECENT).forEachIndexed { i, key -> putIfAbsent(key, i) } }

    /** Whether the user has this emote among the ones they use: sent, or a favorite. */
    fun knows(key: String): Boolean = key in favorites || key in recent || key in usage.counts

    /**
     * 0 (never used, not seen) up to [MAX_SCORE]: a favorite, sent often, sent lately, and used in this chat right now.
     * Levels off, so the hundredth use says less than the third.
     */
    fun score(key: String): Double {
        var sum = 0.0
        if (key in favorites) sum += 10
        usage.counts[key]?.let { sum += 4 * log2(it) }
        recent[key]?.let { sum += 10.0 * (RECENT - it) / RECENT }
        chat[key]?.let { sum += 3.5 * log2(it) }
        return if (sum == 0.0) 0.0 else MAX_SCORE * (1 - exp(-sum / 22))
    }

    /** The emotes picked when [typed], or the start of it, was typed before, and what each gets for that. */
    fun picked(typed: String): Map<String, Double> {
        if (usage.picks.isEmpty()) return emptyMap()
        val word = typed.lowercase()
        return buildMap {
            for (n in 1 until word.length) usage.picks[word.substring(0, n)]?.let { put(it, EARLIER_PICK) }
            usage.picks[word]?.let { put(it, SAME_PICK) }
        }
    }

    /** The emotes of [catalog] that are used at all, by the user or in this chat, most likely ones first. */
    fun usual(catalog: EmoteCatalog, limit: Int): List<Emote> =
        (favorites + recent.keys + usage.counts.keys + chat.keys)
            .mapNotNull { key -> catalog[key]?.let { it to score(key) } }
            .sortedWith(compareBy({ -it.second }, { it.first.name.lowercase() }))
            .take(limit)
            .map { it.first }

    private fun log2(n: Int): Double = ln(1.0 + n) / ln(2.0)

    companion object {
        val None = EmoteHabits(EmoteUsage())
        const val MAX_SCORE = 30.0
        private const val RECENT = 30
        private const val SAME_PICK = 40.0
        private const val EARLIER_PICK = 20.0
    }
}

/**
 * The emotes a chat used in the last few minutes, so what everyone is typing right now is suggested first. Each emote
 * counts once per message. Thread-safe and cheap: called for every message.
 */
class ChatEmoteWindow(private val max: Int = 400, private val keepMillis: Long = 10 * 60_000L) {
    private class Seen(val key: String, val at: Long)
    private val seen = ArrayDeque<Seen>()

    /** The emotes of [message]; older ones (chat history loaded later) are passed over. */
    fun add(message: ChatMessage, now: Long = System.currentTimeMillis()) {
        val at = message.timestampMillis ?: now
        if (now - at > keepMillis) return
        val keys = message.fragments.mapNotNull {
            when (it) {
                is Fragment.Emote -> "${EmoteProvider.Twitch.name}:${it.id}"
                is Fragment.ThirdPartyEmote -> it.emote.key
                else -> null
            }
        }
        if (keys.isEmpty()) return
        synchronized(seen) {
            for (key in keys.distinct()) seen.addLast(Seen(key, at))
            while (seen.size > max) seen.removeFirst()
        }
    }

    /** How many messages of the last minutes had each emote, by [Emote.key]. */
    fun counts(now: Long = System.currentTimeMillis()): Map<String, Int> = synchronized(seen) {
        seen.removeAll { now - it.at > keepMillis }
        HashMap<String, Int>().apply { for (s in seen) merge(s.key, 1, Int::plus) }
    }
}
