package app.ultraviolet.twitch.emotes

import kotlinx.serialization.Serializable
import kotlin.math.pow
import kotlin.math.roundToInt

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
    /** What was typed (lowercase) -> the name of the emote last picked for it from the suggestions; oldest first. */
    val picks: Map<String, String> = emptyMap(),
    /** Emote name -> the names of the ones sent right after it, latest first; oldest first. */
    val followers: Map<String, List<String>> = emptyMap(),
    /** Emote name -> how much and when it was sent. By name: the same emote has another ID in another channel's set. */
    val sent: Map<String, EmoteUse> = emptyMap(),
    /** Channel ID -> what the user did there; the channel written in last at the end. */
    val rooms: Map<String, RoomUsage> = emptyMap(),
) {
    /** [emote] (its name) was picked from the suggestions for [typed], writing in [room]. */
    fun picked(typed: String, emote: String, room: String? = null, max: Int = 300): EmoteUsage {
        val word = typed.trim().lowercase()
        if (word.isEmpty() || word.length > MAX_TYPED) return this
        val next = copy(picks = picks.with(word, emote, max))
        return if (room == null) next else next.inRoom(room) { it.copy(picks = it.picks.with(word, emote, MAX_ROOM_PICKS)) }
    }

    /** [emotes] (those of one sent message, in order) were sent in [room]. */
    fun sent(emotes: List<Emote>, room: String?, now: Long, maxRecent: Int = 50): EmoteUsage {
        if (emotes.isEmpty()) return this
        val once = emotes.distinctBy { it.name }
        fun Map<String, EmoteUse>.plusSent(max: Int, before: (Emote) -> EmoteUse?): Map<String, EmoteUse> {
            val next = this + once.associate { it.name to (this[it.name] ?: before(it)).again(now) }
            if (next.size <= max) return next
            // The ones just sent stay, or a new emote could never get in among many old ones.
            val names = once.mapTo(HashSet()) { it.name }
            return next.entries.sortedByDescending { if (it.key in names) Double.MAX_VALUE else it.value.at(now) }.take(max).associate { it.key to it.value }
        }
        var follow = followers
        emotes.zipWithNext { a, b ->
            if (a.name != b.name) follow = follow.with(a.name, (listOf(b.name) + follow[a.name].orEmpty()).distinct().take(MAX_FOLLOWERS), MAX_SENT)
        }
        val next = used(emotes.map { it.key }, maxRecent).copy(
            followers = follow,
            // What was counted before uses had a time counts as sent until now.
            sent = sent.plusSent(MAX_SENT) { e -> counts[e.key]?.let { EmoteUse(it.toDouble(), now) } },
        )
        return if (room == null) next else next.inRoom(room) { it.copy(sent = it.sent.plusSent(MAX_ROOM_SENT) { null }) }
    }

    /** [keys] (the emotes of one sent message) used now: to the front of [recent], counted (repeats once). */
    fun used(keys: Collection<String>, maxRecent: Int = 50, maxCounted: Int = 300): EmoteUsage {
        val once = keys.distinct()
        if (once.isEmpty()) return this
        val newCounts = HashMap(counts)
        for (k in once) newCounts[k] = (newCounts[k] ?: 0) + 1
        // Over the limit: forget the least used, but not the ones just used, or a new one could never get in.
        val trimmed = if (newCounts.size <= maxCounted) newCounts else
            newCounts.entries.sortedByDescending { if (it.key in once) Int.MAX_VALUE else it.value }.take(maxCounted).associate { it.key to it.value }
        return copy(recent = (once.reversed() + recent.filterNot { it in once }).take(maxRecent), counts = trimmed)
    }

    private fun inRoom(room: String, change: (RoomUsage) -> RoomUsage): EmoteUsage =
        copy(rooms = rooms.with(room, change(rooms[room] ?: RoomUsage()), MAX_ROOMS))

    /** This, as stored, with [newer], what happened before it was read, on top. */
    fun merge(newer: EmoteUsage): EmoteUsage {
        if (newer == EmoteUsage()) return this
        return EmoteUsage(
            favorites = (favorites + newer.favorites).distinct(),
            recent = (newer.recent + recent).distinct(),
            counts = HashMap(counts).apply { newer.counts.forEach { (k, n) -> merge(k, n, Int::plus) } },
            picks = picks - newer.picks.keys + newer.picks,
            followers = followers - newer.followers.keys + newer.followers,
            sent = sent.merge(newer.sent),
            rooms = rooms - newer.rooms.keys + newer.rooms.mapValues { (id, new) ->
                rooms[id]?.let { RoomUsage(it.sent.merge(new.sent), it.picks - new.picks.keys + new.picks) } ?: new
            },
        )
    }

    private fun Map<String, EmoteUse>.merge(newer: Map<String, EmoteUse>): Map<String, EmoteUse> =
        this + newer.mapValues { (name, new) -> this[name]?.let { EmoteUse(it.at(new.last) + new.times, new.last) } ?: new }

    /** With [value] for [key] at the end, and at most [max] entries: the oldest go first. */
    private fun <V> Map<String, V>.with(key: String, value: V, max: Int): Map<String, V> {
        val next = this - key + (key to value)
        return if (next.size <= max) next else next.entries.drop(next.size - max).associate { it.key to it.value }
    }

    fun isFavorite(key: String): Boolean = key in favorites

    /** Adds [key] to the end of [favorites], or takes it out. */
    fun toggleFavorite(key: String, maxFavorites: Int = 200): EmoteUsage =
        copy(favorites = if (key in favorites) favorites - key else (favorites + key).takeLast(maxFavorites))
}

/** Longer words than this aren't remembered as what an emote was picked for. */
private const val MAX_TYPED = 30

/** Emotes remembered as following each one. */
private const val MAX_FOLLOWERS = 3

/** How much is remembered: emotes sent, channels written in, and for each of those the emotes sent and picked. */
private const val MAX_SENT = 400
private const val MAX_ROOMS = 40
private const val MAX_ROOM_SENT = 50
private const val MAX_ROOM_PICKS = 50

/** What the user did with emotes in one channel: [EmoteUsage.sent] and [EmoteUsage.picks] there. */
@Serializable
data class RoomUsage(val sent: Map<String, EmoteUse> = emptyMap(), val picks: Map<String, String> = emptyMap())

/** An emote sent [times] times as of [last] (when it was sent last); a use counts half after [HALF_LIFE]. */
@Serializable
data class EmoteUse(val times: Double, val last: Long) {
    /** How many uses that is by [now]. */
    fun at(now: Long): Double = times * fade(now, HALF_LIFE)

    /** 1 when just sent, half that two days later. */
    fun freshness(now: Long): Double = fade(now, FRESH)

    private fun fade(now: Long, half: Double): Double = 0.5.pow((now - last).coerceAtLeast(0) / half)

    companion object {
        private const val DAY = 24 * 60 * 60_000.0
        private const val HALF_LIFE = 30 * DAY
        private const val FRESH = 2 * DAY
    }
}

/** This, sent once more. */
private fun EmoteUse?.again(now: Long) = EmoteUse(((this?.at(now) ?: 0.0) * 100).roundToInt() / 100.0 + 1, now)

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

    /** The names of this channel's own emotes, Twitch's and 7TV/BTTV/FFZ ones. */
    val own: Set<String> by lazy {
        this.twitch.filter { it.ownerId == channelId }.mapTo(HashSet()) { it.name }
            .apply { index.sets.filter { it.channel }.forEach { set -> set.emotes.mapTo(this) { it.name } } }
    }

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
