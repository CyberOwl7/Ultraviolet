package app.ultraviolet.twitch.emotes

import app.ultraviolet.twitch.chat.ChatMessage
import app.ultraviolet.twitch.chat.Fragment
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.sqrt

/**
 * How likely the user is to want each emote in the channel [room], for ranking suggestions: from what they do with
 * emotes there and anywhere ([usage]), and from what its chat uses. [chat]: how many messages of the last minutes had
 * it ([ChatEmoteWindow]); [often]: how often it was seen there over time; both by [Emote.key]. [own]: names of the
 * channel's own emotes.
 */
class EmoteHabits(
    val usage: EmoteUsage,
    val chat: Map<String, Int> = emptyMap(),
    private val room: String? = null,
    private val often: Map<String, Int> = emptyMap(),
    private val own: Set<String> = emptySet(),
    private val now: Long = System.currentTimeMillis(),
    private val expected: Set<String> = emptySet(),
) {
    private val here = room?.let { usage.rooms[it] } ?: RoomUsage()
    private val favorites = usage.favorites.toHashSet()
    private val recent = HashMap<String, Int>().apply { usage.recent.take(RECENT).forEachIndexed { i, key -> putIfAbsent(key, i) } }
    private val oftenMost = maxOf(often.values.maxOrNull() ?: 0, OFTEN_LEAST)

    /** These habits right after [before] in a message: it again, and what usually follows it, are likelier. */
    fun after(before: Emote): EmoteHabits =
        EmoteHabits(usage, chat, room, often, own, now, usage.followers[before.name].orEmpty().toHashSet() + before.name)

    /** Whether the user has this emote among the ones they use: sent (one of this name, in any channel), or a favorite. */
    fun knows(emote: Emote): Boolean =
        emote.name in usage.sent || emote.key.let { it in favorites || it in recent || it in usage.counts }

    /**
     * 0 (never used, not seen) up to [MAX_SCORE]. Counts most: sent in this channel; then sent anywhere, lately sent, a
     * favorite, all over chat right now, common in this chat, and one of the channel's own. Each levels off, and use fades
     * over the months (see [EmoteUse]), so a new favorite soon passes one from last year.
     */
    fun score(emote: Emote): Double {
        val key = emote.key
        var sum = 0.0
        if (key in favorites) sum += 10
        val use = usage.sent[emote.name]
        if (use != null) {
            sum += 4 * log2(use.at(now)) + 8 * use.freshness(now)
        } else {
            // Counted before uses had a time.
            usage.counts[key]?.let { sum += 4 * log2(it.toDouble()) }
            recent[key]?.let { sum += 8.0 * (RECENT - it) / RECENT }
        }
        here.sent[emote.name]?.let { sum += 8 * log2(it.at(now)) }
        chat[key]?.let { sum += 3.5 * log2(it.toDouble()) }
        often[key]?.let { sum += 8 * sqrt(it.toDouble() / oftenMost) }
        if (emote.name in expected) sum += 8
        if (emote.name in own) sum += 1.5
        return if (sum == 0.0) 0.0 else MAX_SCORE * (1 - exp(-sum / 28))
    }

    /**
     * The emotes (names) picked when [typed], or the start of it, was typed before, and what each gets for that. The
     * pick made in this channel says more than one made elsewhere.
     */
    fun picked(typed: String): Map<String, Double> {
        if (usage.picks.isEmpty() && here.picks.isEmpty()) return emptyMap()
        val word = typed.lowercase()
        return buildMap {
            for (n in 1..word.length) {
                val start = word.substring(0, n)
                val whole = n == word.length
                usage.picks[start]?.let { put(it, if (whole) SAME_PICK else EARLIER_PICK) }
                here.picks[start]?.let { put(it, (if (whole) SAME_PICK else EARLIER_PICK) + PICKED_HERE) }
            }
        }
    }

    /** The emotes of [catalog] that are used at all, by the user or in this chat, most likely ones first. */
    fun usual(catalog: EmoteCatalog, limit: Int): List<Emote> =
        ((favorites + recent.keys + usage.counts.keys + chat.keys + often.keys).mapNotNull { catalog[it] } +
            (usage.sent.keys + here.sent.keys).mapNotNull { catalog.named(it) })
            .distinctBy { it.name }
            .map { it to score(it) }
            .sortedWith(compareBy({ -it.second }, { it.first.name.lowercase() }))
            .take(limit)
            .map { it.first }

    private fun log2(n: Double): Double = ln(1 + n) / ln(2.0)

    companion object {
        val None = EmoteHabits(EmoteUsage(), now = 0)
        const val MAX_SCORE = 30.0
        private const val RECENT = 30
        private const val SAME_PICK = 40.0
        private const val EARLIER_PICK = 20.0
        private const val PICKED_HERE = 8.0

        /** In a chat seen only a little, a few uses don't make an emote its most common one. */
        private const val OFTEN_LEAST = 20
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
