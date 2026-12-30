package app.ultraviolet.streaks

/**
 * Why the background lurk plays a stream: to keep its watch streak (until watched), for watch time by turns, to
 * earn a drops campaign's drops (DropFarm), because the user asked for this stream (a go-live notification's Lurk), or
 * because the channel lurked before raided this one (Settings › Live events › Follow raids).
 */
enum class LurkPurpose { Streak, Balance, Drops, User, Raid }

/**
 * A live stream the background lurk could play: [channelId]'s [streamId], started at [startedAtMillis] (0: not
 * known); [streakNeeded]: not watched (or not confirmed) for the streak yet; on the watch streak list
 * ([streakListed]) and/or the auto-lurk list ([lurkListed]); [lurkedMs]: how long it was lurked in this stream;
 * [priority]: creator support with priority (CreatorSupport), lurked by turns ahead of the rest of the list;
 * [percent]: the channel's lurk priority (0 to 100), its weight among the turns ([LurkPlan.takesTurns]).
 */
data class LurkCandidate(
    val channelId: String,
    val streamId: String,
    val startedAtMillis: Long,
    val streakNeeded: Boolean,
    val streakListed: Boolean,
    val lurkListed: Boolean,
    val lurkedMs: Long = 0L,
    val priority: Boolean = false,
    val percent: Int = LurkPlan.DEFAULT_PERCENT,
)

data class LurkPick(val candidate: LurkCandidate, val purpose: LurkPurpose)

/** A background lurk playing now: [channelId] for [purpose]. */
data class RunningLurk(val channelId: String, val purpose: LurkPurpose)

/** Where a pick plays: a free lane, or in place of the lurks in [Replace.channelIds] (all of them have to end). */
sealed interface LurkSlot {
    data object Free : LurkSlot
    data class Replace(val channelIds: List<String>) : LurkSlot
}

/**
 * Which live streams the background lurk plays next, at most [MAX_CONCURRENT] at once. Streaks first: streams not yet watched for the streak, the
 * watch streak list's before the auto-lurk list's, and among them the longest running first (the likeliest to end
 * soon); each only until it counts as watched. Then the auto-lurk list by turns, the stream furthest behind its share
 * first: a channel's lurk priority ([LurkCandidate.percent]) weighs its time, so one at 100% gets up to twice the time
 * of one at 50%; at 0% it gets no turns. Streaks don't look at the percentage: each needs only minutes, and all are to
 * be kept. A channel only on the watch streak list isn't lurked once its streak is watched.
 * A [LurkCandidate.priority] stream goes first among the turns, and may take over from another lurk by turns.
 * Streams the user stopped a lurk in ([stopped]) are left alone.
 */
object LurkPlan {
    /** Every stream there is to lurk, the best first: the next one is tried when one can't be played. */
    fun order(candidates: List<LurkCandidate>, stopped: Set<String> = emptySet()): List<LurkPick> {
        val open = candidates.filter { it.streamId !in stopped }
        val streaks = open.filter { it.streakNeeded }
            .sortedWith(compareByDescending<LurkCandidate> { it.streakListed }.thenBy { startOrLast(it) })
            .map { LurkPick(it, LurkPurpose.Streak) }
        val turns = open.filter { it.lurkListed && !it.streakNeeded && takesTurns(it.percent, it.priority) }
            .sortedWith(
                compareByDescending<LurkCandidate> { it.priority }
                    .thenBy { it.lurkedMs.toDouble() / it.percent.coerceAtLeast(1) }
                    .thenByDescending { it.percent }
                    .thenBy { startOrLast(it) },
            )
            .map { LurkPick(it, LurkPurpose.Balance) }
        return streaks + turns
    }

    /** Whether a channel at lurk priority [percent] is lurked by turns; creator support's [priority] switch always is. */
    fun takesTurns(percent: Int, priority: Boolean): Boolean = priority || percent > 0

    /**
     * Whether [pick] takes over from the lurk running now ([activeChannelId], for [activePurpose], [activePriority]):
     * a stream whose streak is still to keep cuts a lurk by turns or for drops short, a drops lurk and a priority
     * stream ([LurkCandidate.priority]) cut a lurk by turns short (a priority one only one that isn't); otherwise the
     * running one plays its time out.
     */
    fun replaces(pick: LurkPick, activeChannelId: String, activePurpose: LurkPurpose, activePriority: Boolean = false): Boolean =
        pick.candidate.channelId != activeChannelId && when (activePurpose) {
            // The user's own choice plays until they stop it.
            LurkPurpose.Streak, LurkPurpose.User -> false
            // A drops lurk and a raid gone along with give way to a streak only.
            LurkPurpose.Drops, LurkPurpose.Raid -> pick.purpose == LurkPurpose.Streak
            LurkPurpose.Balance -> pick.purpose == LurkPurpose.Streak || pick.purpose == LurkPurpose.Drops ||
                (pick.candidate.priority && !activePriority)
        }

    /**
     * Whether a lurk playing for [purpose] goes on now that its channel is on the watch streak list ([streakListed]), on
     * the auto-lurk list ([lurkListed]) or lurked for creator support ([creator]). Taken off what it was picked from, it ends;
     * so does a lurk by turns once its channel gets none ([turns], see [takesTurns]).
     */
    fun stillPicked(purpose: LurkPurpose, streakListed: Boolean, lurkListed: Boolean, creator: Boolean, turns: Boolean = true): Boolean = when (purpose) {
        LurkPurpose.Streak -> streakListed || lurkListed || creator
        LurkPurpose.Balance -> (lurkListed || creator) && turns
        // Not picked from the lists: Drops › Farm drops, the user's own Lurk and a raid have their own end.
        LurkPurpose.Drops, LurkPurpose.User, LurkPurpose.Raid -> true
    }

    /**
     * What the lurk in a raided channel is for when the one raiding was lurked for [purpose]: the user's own goes on as
     * theirs, any other plays for the time of a turn. Null: not followed, as a drops lurk is there for its campaign.
     */
    fun afterRaid(purpose: LurkPurpose): LurkPurpose? = when (purpose) {
        LurkPurpose.User -> LurkPurpose.User
        LurkPurpose.Drops -> null
        LurkPurpose.Streak, LurkPurpose.Balance, LurkPurpose.Raid -> LurkPurpose.Raid
    }

    /**
     * Where [pick] can play now, with [running] lurks playing and [free] lanes left (see BackgroundPlayer.free):
     * a free lane, else in place of lurks it may cut short ([replaces]; [priorityIds]: running channels with
     * priority): one, or more when [free] is below 0 (the user opened a stream while every lane was taken). Null: not
     * now (already playing, or ending those lurks wouldn't make room).
     */
    fun slotFor(pick: LurkPick, running: List<RunningLurk>, free: Int, priorityIds: Set<String> = emptySet()): LurkSlot? {
        if (running.any { it.channelId == pick.candidate.channelId }) return null
        if (free > 0) return LurkSlot.Free
        val needed = 1 - free
        val give = running.filter { replaces(pick, it.channelId, it.purpose, it.channelId in priorityIds) }
        return if (give.size < needed) null else LurkSlot.Replace(give.take(needed).map { it.channelId })
    }

    /**
     * [slotFor] a stream the user asked for: it may end any lurk the app started by itself, by turns first, one for a
     * streak last. One of the same channel always goes: this one takes its place.
     */
    fun slotForUser(channelId: String, running: List<RunningLurk>, free: Int): LurkSlot? {
        val same = running.filter { it.channelId == channelId }
        val needed = 1 - free - same.size
        val give = running.filter { it.channelId != channelId && it.purpose != LurkPurpose.User }
            .sortedBy { GIVES_WAY.indexOf(it.purpose) }
        if (give.size < needed) return null
        val replace = same + give.take(needed.coerceAtLeast(0))
        return if (replace.isEmpty()) LurkSlot.Free else LurkSlot.Replace(replace.map { it.channelId })
    }

    private val GIVES_WAY = listOf(LurkPurpose.Balance, LurkPurpose.Raid, LurkPurpose.Drops, LurkPurpose.Streak)

    /**
     * How many channels Twitch credits watch time to at once for one account: two (the limit that drop and channel
     * point tools work to, e.g. Twitch-Channel-Points-Miner-v2: "you can't watch more than two channels at one
     * time"). The user's own stream in the app takes one of them.
     */
    const val MAX_CONCURRENT = 2

    /** The lurk priority of a channel whose user set none: half, so that it can be raised as well as lowered. */
    const val DEFAULT_PERCENT = 50

    /** How long a lurk for the streak plays (time the picture actually moved): until it counts as watched, with a margin. */
    const val STREAK_LURK_MS = WatchStreaks.WATCHED_AFTER_MS + 60_000L

    /** The most wall-clock time a lurk for the streak gets to play [STREAK_LURK_MS] in (buffering, stalls). */
    const val STREAK_LURK_MAX_MS = 2 * STREAK_LURK_MS

    private fun startOrLast(c: LurkCandidate): Long = if (c.startedAtMillis > 0) c.startedAtMillis else Long.MAX_VALUE
}
