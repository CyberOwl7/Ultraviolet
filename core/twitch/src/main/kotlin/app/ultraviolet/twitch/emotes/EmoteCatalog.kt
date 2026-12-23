package app.ultraviolet.twitch.emotes

import kotlinx.serialization.Serializable

/**
 * How the user has used emotes, for the picker's Favorites, Recently used and Most used and for ranking suggestions
 * ([EmoteHabits]). Keys are [Emote.key]; [recent] is newest first. Stored on the phone as it is here, so renaming a
 * field loses what was stored.
 */
@Serializable
data class EmoteUsage(
    val favorites: List<String> = emptyList(),
    val recent: List<String> = emptyList(),
    val counts: Map<String, Int> = emptyMap(),
    /** What was typed (lowercase) -> the emote last picked for it from the suggestions; oldest first. */
    val picks: Map<String, String> = emptyMap(),
    /** Emote -> the ones sent right after it, latest first; oldest first. */
    val followers: Map<String, List<String>> = emptyMap(),
) {
    /** [emote] (a key) was picked from the suggestions for [typed]. */
    fun picked(typed: String, emote: String, max: Int = 300): EmoteUsage {
        val word = typed.lowercase()
        if (word.isEmpty() || word.length > MAX_TYPED) return this
        return copy(picks = (picks - word + (word to emote)).newest(max))
    }

    /** [keys] (the emotes of one sent message, in order) used now: to the front of [recent], counted (repeats once). */
    fun used(keys: Collection<String>, maxRecent: Int = 50, maxCounted: Int = 300): EmoteUsage {
        val once = keys.distinct()
        if (once.isEmpty()) return this
        val newCounts = HashMap(counts)
        for (k in once) newCounts[k] = (newCounts[k] ?: 0) + 1
        // Over the limit: forget the least used (recent ones are safe in [recent] anyway).
        val trimmed = if (newCounts.size <= maxCounted) newCounts else
            newCounts.entries.sortedByDescending { it.value }.take(maxCounted).associate { it.key to it.value }
        var follow = followers
        keys.zipWithNext { a, b -> if (a != b) follow = follow - a + (a to (listOf(b) + follow[a].orEmpty()).distinct().take(MAX_FOLLOWERS)) }
        return copy(
            recent = (once.reversed() + recent.filterNot { it in once }).take(maxRecent),
            counts = trimmed,
            followers = follow.newest(maxCounted),
        )
    }

    private fun <V> Map<String, V>.newest(max: Int): Map<String, V> =
        if (size <= max) this else entries.drop(size - max).associate { it.key to it.value }

    fun isFavorite(key: String): Boolean = key in favorites

    /** Adds [key] to the end of [favorites], or takes it out. */
    fun toggleFavorite(key: String, maxFavorites: Int = 200): EmoteUsage =
        copy(favorites = if (key in favorites) favorites - key else (favorites + key).takeLast(maxFavorites))
}

/** Longer words than this aren't remembered as what an emote was picked for. */
private const val MAX_TYPED = 30

/** Emotes remembered as following each one. */
private const val MAX_FOLLOWERS = 3

/** The emotes of [usable] whose names are words of [text] (what a sent message used), in order of appearance. */
fun emotesIn(text: String, usable: List<Emote>): List<Emote> {
    if (usable.isEmpty()) return emptyList()
    val byName = usable.associateBy { it.name }
    return text.split(' ', '\n', '\t').mapNotNull { byName[it] }
}

/** A group in the emote picker. [ownerId] is set for [Kind.OtherChannel]; [provider] for third-party groups. */
data class EmoteSection(
    val kind: Kind,
    val emotes: List<Emote>,
    val provider: EmoteProvider? = null,
    val ownerId: String? = null,
) {
    enum class Kind { Favorites, Recent, MostUsed, Channel, ChannelThirdParty, OtherChannel, TwitchSpecial, TwitchGlobal, ThirdPartyGlobal }

    /** Stable and unique within one picker. */
    val id: String get() = listOfNotNull(kind.name, provider?.name, ownerId).joinToString(":")
}

/**
 * Everything the user can type in one channel ([channelId]), and nothing else:
 * - their Twitch emotes ([twitch], from `GET /chat/emotes/user?broadcaster_id=<channelId>`) except other channels'
 *   follower emotes, which Twitch only lets you use in their own channel;
 * - the channel's and the global 7TV/BTTV/FFZ emotes in [index] (one emote per name, by precedence); other
 *   channels' third-party emotes never are in it.
 *
 * The picker groups them ([sections]), search ranks them ([search]); autocomplete uses [usable].
 */
class EmoteCatalog(val channelId: String, twitch: List<Emote>, val index: EmoteIndex) {
    /** The user's Twitch emotes that work here. */
    val twitch: List<Emote> = twitch.filter { isUsableTwitch(it) }.distinctBy { it.key }

    /** Every emote usable here, each name once: Twitch's first (Twitch itself turns those names into emotes). */
    val usable: List<Emote> = (this.twitch + index.all).distinctBy { it.name }

    private val byKey: Map<String, Emote> = usable.associateBy { it.key }
    private val byName: Map<String, Emote> = usable.associateBy { it.name }

    operator fun get(key: String): Emote? = byKey[key]

    /** The emote [name] (as Twitch and chat apps read it: case counts) turns into here. */
    fun named(name: String): Emote? = byName[name]

    /** 7TV's and BTTV's emotes that are drawn over the one before them. */
    val overlays: List<Emote> = usable.filter { it.zeroWidth }

    /** Whether typing [emote]'s name here shows that very emote. */
    fun isUsable(emote: Emote): Boolean = byKey[emote.key] != null

    private fun isUsableTwitch(emote: Emote): Boolean = !(emote.type == FOLLOWER && emote.ownerId != channelId)

    /**
     * The picker's groups, empty ones left out: Favorites, Recently used, Most used, this channel (its Twitch
     * emotes, then its 7TV/BTTV/FFZ), other channels' Twitch emotes (one group per channel, the ones used most
     * first), Twitch's special emotes (Prime, Turbo, Hype Train, rewards, ...), Twitch global, third-party global.
     */
    fun sections(usage: EmoteUsage, recentLimit: Int = 24, mostUsedLimit: Int = 24): List<EmoteSection> = buildList {
        add(EmoteSection(EmoteSection.Kind.Favorites, usage.favorites.mapNotNull { byKey[it] }.distinctBy { it.key }))
        add(EmoteSection(EmoteSection.Kind.Recent, usage.recent.mapNotNull { byKey[it] }.distinctBy { it.key }.take(recentLimit)))
        val mostUsed = usage.counts.entries.asSequence()
            .filter { it.value >= MOST_USED_MIN }
            .sortedByDescending { it.value }
            .mapNotNull { byKey[it.key] }
            .take(mostUsedLimit)
            .toList()
        add(EmoteSection(EmoteSection.Kind.MostUsed, mostUsed))

        add(EmoteSection(EmoteSection.Kind.Channel, twitch.filter { it.ownerId == channelId }.sortedWith(channelOrder)))
        // One section per provider (a channel can have more than one set of a provider, e.g. 7TV's personal sets),
        // and each emote once: the same emote can be in a set twice or in two sets (the picker keys by it).
        index.sets.filter { it.channel }.groupBy { it.provider }.forEach { (provider, sets) ->
            val emotes = sets.flatMap { set -> set.emotes.filter { isUsable(it) } }.distinctBy { it.key to it.name }
            add(EmoteSection(EmoteSection.Kind.ChannelThirdParty, emotes, provider = provider))
        }

        val others = twitch.filter { it.ownerId != null && it.ownerId != channelId }.groupBy { it.ownerId!! }
        val favorites = usage.favorites.toHashSet()
        val scores = others.mapValues { (_, emotes) ->
            emotes.sumOf { usage.counts[it.key] ?: 0 } + if (emotes.any { it.key in favorites }) 1_000_000 else 0
        }
        others.entries.sortedByDescending { scores.getValue(it.key) }.forEach { (owner, emotes) ->
            add(EmoteSection(EmoteSection.Kind.OtherChannel, emotes.sortedWith(channelOrder), ownerId = owner))
        }

        val ownerless = twitch.filter { it.ownerId == null }
        add(EmoteSection(EmoteSection.Kind.TwitchSpecial, ownerless.filter { it.type !in PLAIN_GLOBAL_TYPES }))
        add(EmoteSection(EmoteSection.Kind.TwitchGlobal, ownerless.filter { it.type in PLAIN_GLOBAL_TYPES }))
        for (set in index.sets.filter { !it.channel }) {
            add(EmoteSection(EmoteSection.Kind.ThirdPartyGlobal, set.emotes.filter { isUsable(it) }, provider = set.provider))
        }
    }.uniqueForPicker()

    /**
     * Usable emotes that fit [query] (any case; see [rankEmotes], loosely: also word starts like "fgm", meanings like
     * "laugh", typos and letters in order), best first.
     */
    fun search(query: String, habits: EmoteHabits = EmoteHabits.None, limit: Int = 300): List<Emote> {
        val q = query.trim()
        if (q.isEmpty()) return emptyList()
        val pool = usable.asSequence().distinctBy { it.key } // the picker keys its cells by emote key
        return rankEmotes(q, pool, loose = true, habits = habits).take(limit)
    }

    companion object {
        const val FOLLOWER = "follower"

        /** Used at least this often to be in "Most used" (once is what "Recently used" is for). */
        const val MOST_USED_MIN = 2

        /** Twitch types of emotes everyone has; other owner-less ones (Prime, Turbo, Hype Train, ...) are "special". */
        val PLAIN_GLOBAL_TYPES = setOf("globals", "smilies", "none", "")

        /** A channel's Twitch emotes: follower, then subscriber tiers 1-3, then Bits tier, then the rest. */
        private val channelOrder = compareBy<Emote>(
            {
                when (it.type) {
                    FOLLOWER -> 0
                    "subscriptions" -> 1
                    "bitstier" -> 2
                    else -> 3
                }
            },
            { it.tier },
        )
    }
}

/**
 * The picker keys its groups by [EmoteSection.id] and its cells by group id + [Emote.key], and Compose crashes on a
 * repeated key. A provider can list the same emote twice (one emote under two names in a 7TV set, or two copies of
 * a channel's set while one is still loading), so groups with the same id are merged, each emote is kept once per
 * group (the first name wins), and empty groups are left out.
 */
internal fun List<EmoteSection>.uniqueForPicker(): List<EmoteSection> =
    groupBy { it.id }.values.map { same ->
        same.first().copy(emotes = same.flatMap { it.emotes }.distinctBy { it.key })
    }.filter { it.emotes.isNotEmpty() }
