package app.ultraviolet.twitch.events

/**
 * What runs in a channel besides its stream, as Twitch's own clients show it over the chat: its gift sub event, the
 * leaderboards, the streamer's goals, sponsors and a charity drive. Read by [ChannelNowGql], kept current by [ChannelNowUpdates].
 */
data class ChannelNow(
    val gifts: GiftEvent? = null,
    val leaderboards: List<Leaderboard> = emptyList(),
    val goals: List<CreatorGoal> = emptyList(),
    val sponsors: List<Sponsor> = emptyList(),
    val charity: CharityDrive? = null,
)

/**
 * Twitch's gift sub event ("Level 2, 2 more gift subs to reach Level 3"): while Twitch sells gift subs cheaper, the gifts in
 * a channel add up to levels that unlock emotes and badges. Its website calls this a promo train; the event's name, colours
 * and pictures aren't in the data (see [EventBook]).
 */
data class GiftEvent(
    val id: String,
    /** The level being filled; the one reached is one less ([level]). */
    val filling: Int,
    /** Points this level takes, and how many of them are there. */
    val goal: Long,
    val progress: Long,
    /** All points since the event began. */
    val total: Long,
    /** Points one Tier 1 gift sub counts for; 0 when Twitch doesn't say. */
    val giftWorth: Long,
    val endsAtMillis: Long?,
    val rewards: List<LevelReward> = emptyList(),
    val topGifters: List<Ranked> = emptyList(),
    /** Whether Twitch wants the event's partner shown in this channel. */
    val partnerShown: Boolean = false,
) {
    val level: Int get() = (filling - 1).coerceAtLeast(0)

    /** Gift subs (Tier 1) missing to the next level, or null when Twitch doesn't say what they count for. */
    val giftsLeft: Int? get() = if (giftWorth <= 0 || goal <= 0) null else ((goal - progress).coerceAtLeast(0) + giftWorth - 1).div(giftWorth).toInt()

    /** How full the level is, 0 to 1. */
    val fraction: Float get() = if (goal <= 0) 0f else (progress.toFloat() / goal).coerceIn(0f, 1f)

    /** The next level that unlocks something, or null once all of it is unlocked. */
    val nextReward: Int? get() = rewards.map { it.level }.filter { it > level }.minOrNull()

    fun over(nowMs: Long): Boolean = endsAtMillis != null && endsAtMillis <= nowMs
}

/** Something a level unlocks for those who took part: an emote or a badge. */
data class LevelReward(val level: Int, val id: String, val name: String, val imageUrl: String?, val badge: Boolean = false)

/** One line of a leaderboard; [clip] when it ranks clips (the user is then who made it). */
data class Ranked(val rank: Int, val score: Long, val userId: String, val login: String, val name: String, val clip: RankedClip? = null)

data class RankedClip(val slug: String, val title: String, val url: String, val thumbnailUrl: String?)

/** Who gives the most in a channel, or its most watched clips, over the period the streamer chose. */
data class Leaderboard(
    val kind: Kind,
    /** The topic that tells of changes, or null when there is none ([Kind.Clips]). */
    val topic: String?,
    val period: Period,
    val rows: List<Ranked>,
    /** The viewer's own place, with the twitch.tv login. */
    val own: Place? = null,
    /** When it starts over (epoch ms), or null. */
    val endsAtMillis: Long? = null,
) {
    enum class Kind { Gifts, Bits, Clips }
    enum class Period { Day, Week, Month, AllTime, Unknown }
    data class Place(val rank: Int, val score: Long)
}

/** A goal the streamer set, with the colours chosen for it (`#RRGGBB`, or null). */
data class CreatorGoal(
    val id: String,
    /** Twitch's word: FOLLOWERS, SUBS, SUB_POINTS, NEW_SUBS, NEW_SUB_POINTS, NEW_BITS, NEW_CHEERERS. */
    val type: String,
    val description: String,
    val current: Long,
    val target: Long,
    val color: String? = null,
) {
    val reached: Boolean get() = target in 1..current
    val fraction: Float get() = if (target <= 0) 0f else (current.toFloat() / target).coerceIn(0f, 1f)
}

/** A sponsor of the channel, as Twitch's website puts it over the chat. */
data class Sponsor(
    val id: String,
    val kind: Kind,
    val name: String,
    /** The sponsor's sentence, or empty. */
    val message: String = "",
    /** Where its button leads (https), or null. */
    val url: String? = null,
    val logoUrl: String? = null,
    val color: String? = null,
    val current: Long = 0,
    val target: Long = 0,
    val endsAtMillis: Long? = null,
) {
    enum class Kind {
        /** The sponsor's picture and button around the stream. */
        Banner,
        /** The sponsor pays part of new subs. */
        SubDiscount,
        /** The sponsor adds gift subs to those viewers give. */
        GiftMatch,
    }
}

data class CharityDrive(val id: String, val name: String, val logoUrl: String?, val raised: Long, val target: Long)
