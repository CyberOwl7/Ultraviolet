package app.ultraviolet.ui.home

import app.ultraviolet.twitch.helix.ChannelSearchResult
import app.ultraviolet.twitch.publicapi.ChannelStats
import kotlin.math.log10

/** Orders Browse's channel search results: Helix returns them by text match alone, so tiny namesakes come first. Pure. */
object ChannelRanking {
    /** The name typed in full always comes first, however small the channel. */
    private const val EXACT = 100.0
    private const val PREFIX = 2.0
    private const val CONTAINS = 1.0
    private const val PARTNER = 1.5
    private const val AFFILIATE = 0.3
    private const val LIVE = 1.0

    /** [text] as names are compared: "Kai Cenat" and "kai_cenat" are both "kaicenat". */
    fun normalize(text: String): String = text.lowercase().filter { it.isLetterOrDigit() }

    /**
     * [results] best first. Each factor of ten in followers is worth one point, about as much as being live or a
     * closer name match; Partners (the verified tick) get a bit more. Equal scores keep Twitch's order.
     */
    fun rank(query: String, results: List<ChannelSearchResult>, stats: Map<String, ChannelStats>): List<ChannelSearchResult> =
        results.distinctBy { it.id }
            .map { it to score(query, it, stats[it.id]) }
            .sortedByDescending { it.second }
            .map { it.first }

    private fun score(query: String, channel: ChannelSearchResult, stats: ChannelStats?): Double {
        val size = log10((stats?.followers ?: 0).coerceAtLeast(0) + 1.0)
        val status = when {
            stats?.partner == true -> PARTNER
            stats?.affiliate == true -> AFFILIATE
            else -> 0.0
        }
        return match(query, channel) + size + status + if (channel.isLive) LIVE else 0.0
    }

    private fun match(query: String, channel: ChannelSearchResult): Double {
        if (channel.login.equals(query.trim(), ignoreCase = true)) return EXACT
        val q = normalize(query)
        if (q.isEmpty()) return 0.0
        val names = listOf(normalize(channel.login), normalize(channel.displayName))
        return when {
            names.any { it.startsWith(q) } -> PREFIX
            names.any { q in it } -> CONTAINS
            else -> 0.0
        }
    }

    /** Whether the app creator's channel stays on top: nothing typed yet, or what is typed so far begins its name. */
    fun pinsCreator(query: String, creator: ChannelSearchResult): Boolean {
        if (query.isBlank()) return true
        val q = normalize(query)
        return q.isNotEmpty() && (normalize(creator.login).startsWith(q) || normalize(creator.displayName).startsWith(q))
    }
}
