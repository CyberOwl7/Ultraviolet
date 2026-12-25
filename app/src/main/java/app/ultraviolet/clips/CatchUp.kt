package app.ultraviolet.clips

import app.ultraviolet.twitch.helix.Clip
import app.ultraviolet.ui.common.epochMillis
import kotlin.math.abs

/** A channel to catch up on: its clips made after [since]. */
data class CatchUpChannel(
    val id: String,
    val login: String,
    val name: String,
    val avatarUrl: String,
    /** Epoch ms. */
    val since: Long,
    /** [since] is when the user last watched it here; false: not known, so the last days. */
    val watched: Boolean,
)

/** A channel with the clips picked for it, the best first. */
data class ChannelClips(val channel: CatchUpChannel, val clips: List<Clip>)

/** Picks what was missed: which channels to ask Twitch about, and which of their clips to show. Pure. */
object CatchUp {
    /** Clips older than this aren't news any more, however long ago the channel was watched. */
    const val MAX_AGE_MS = 14L * 24 * 60 * 60_000
    /** For a channel the app doesn't know the last visit of. */
    const val DEFAULT_AGE_MS = 7L * 24 * 60 * 60_000
    /** A visit this recent leaves nothing to catch up on. */
    const val MIN_AGE_MS = 60 * 60_000L

    private const val FEW = 3
    private const val MORE = 5
    /** After this long away, [MORE] clips of a channel instead of [FEW]. */
    private const val LONG_AWAY_MS = 3L * 24 * 60 * 60_000
    /** Clips that start this close behind another's end show the same moment. */
    private const val SAME_MOMENT_S = 10
    /** Without a past broadcast to compare: made this close together. */
    private const val SAME_MOMENT_MADE_MS = 60_000L

    /** A followed or saved channel, with what the app knows about it. */
    data class Known(
        val id: String,
        val login: String,
        val name: String,
        val avatarUrl: String,
        /** When the user last watched it here (epoch ms); null: not known. */
        val lastWatched: Long?,
        /** When the app last saw it live; 0: never. */
        val lastLive: Long,
        val watchedSeconds: Long,
    )

    /**
     * The channels worth asking about, the likeliest first: seen live since they were last watched before those that
     * may not have been live at all, and among each the most watched ones first. [caughtUpAt]: the user said they are
     * caught up then (0: never).
     */
    fun channels(known: List<Known>, now: Long, caughtUpAt: Long): List<CatchUpChannel> = known
        .map { k ->
            val from = k.lastWatched ?: (now - DEFAULT_AGE_MS)
            k to CatchUpChannel(k.id, k.login, k.name, k.avatarUrl, maxOf(from, caughtUpAt, now - MAX_AGE_MS), watched = k.lastWatched != null)
        }
        .filter { (_, c) -> now - c.since >= MIN_AGE_MS }
        .sortedWith(
            compareByDescending<Pair<Known, CatchUpChannel>> { (k, c) -> k.lastLive > c.since }
                .thenByDescending { (k, _) -> k.watchedSeconds }
                .thenByDescending { (k, _) -> k.lastLive },
        )
        .map { it.second }

    /** The best of [clips] (a channel's, any order): most viewed first, each moment once, none of the [seen] ones. */
    fun pick(clips: List<Clip>, since: Long, now: Long, seen: Set<String>): List<Clip> {
        val most = if (now - since > LONG_AWAY_MS) MORE else FEW
        val picked = mutableListOf<Clip>()
        // A moment whose best clip was seen is over with too, so the seen ones take part in telling moments apart.
        val moments = mutableListOf<Clip>()
        for (clip in clips.sortedByDescending { it.viewCount }) {
            if (picked.size == most) break
            if (moments.any { sameMoment(it, clip) }) continue
            moments += clip
            if (clip.id !in seen) picked += clip
        }
        return picked
    }

    internal fun sameMoment(a: Clip, b: Clip): Boolean {
        if (a.id == b.id) return true
        val from = a.vodOffset
        val other = b.vodOffset
        if (from != null && other != null && a.videoId.isNotEmpty() && b.videoId.isNotEmpty()) {
            return a.videoId == b.videoId && from < other + b.duration + SAME_MOMENT_S && other < from + a.duration + SAME_MOMENT_S
        }
        val made = epochMillis(a.createdAt) ?: return false
        return abs(made - (epochMillis(b.createdAt) ?: return false)) < SAME_MOMENT_MADE_MS
    }
}
