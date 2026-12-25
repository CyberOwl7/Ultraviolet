package app.ultraviolet.ui.home

import app.ultraviolet.channels.SavedChannel
import app.ultraviolet.follows.FollowedEntry
import app.ultraviolet.twitch.helix.ChannelSchedule
import app.ultraviolet.twitch.helix.Stream
import app.ultraviolet.ui.common.epochMillis
import app.ultraviolet.ui.follow.ChannelRef

/** A live channel on the Following page: followed on Twitch, saved on the phone, or both. */
data class LiveEntry(val stream: Stream, val followed: Boolean, val saved: Boolean)

/** An offline channel on the Following page. */
data class OfflineEntry(
    val id: String,
    val login: String,
    val displayName: String,
    val avatarUrl: String,
    val followed: Boolean,
    val saved: Boolean,
    /** When the app last saw it live (epoch ms), 0 = not in the last months. */
    val lastLive: Long = 0,
)

/** The Following page: Twitch follows and channels saved on the phone in one list, live first. */
data class FollowingFeed(val live: List<LiveEntry>, val offline: List<OfflineEntry>) {
    /** Without the muted channels (MutedChannels: still followed, never shown). */
    fun without(muted: Set<String>): FollowingFeed =
        if (muted.isEmpty()) this else FollowingFeed(live.filter { it.stream.userId !in muted }, offline.filter { it.id !in muted })

    /** All of the channels, by name; [avatars] (ID -> picture) for the live ones, whose streams come without. */
    fun channels(avatars: Map<String, String>): List<ChannelRef> = (
        live.map { (s, _, _) -> ChannelRef(s.userId, s.userLogin, s.userName, avatars[s.userId].orEmpty()) } +
            offline.map { ChannelRef(it.id, it.login, it.displayName, it.avatarUrl) }
        ).sortedBy { it.displayName.lowercase() }

    companion object {
        /**
         * Merges [followedLive] and [savedLive] streams with the [followed] and [saved] channel lists: each channel
         * once, live ones by viewers, offline ones most recently seen live first ([lastSeen]: id -> epoch ms), then
         * by name. A channel counts as live when it is in either live list.
         */
        fun merge(
            followedLive: List<Stream>,
            savedLive: List<Stream>,
            followed: List<FollowedEntry>,
            saved: List<SavedChannel>,
            lastSeen: Map<String, Long> = emptyMap(),
        ): FollowingFeed {
            val followedIds = followed.map { it.id }.toSet() + followedLive.map { it.userId }
            val savedIds = saved.map { it.id }.toSet()
            val live = (followedLive + savedLive).distinctBy { it.userId }
                .sortedByDescending { it.viewerCount }
                .map { LiveEntry(it, it.userId in followedIds, it.userId in savedIds) }
            val liveIds = live.map { it.stream.userId }.toSet()
            val offline = (
                followed.map { OfflineEntry(it.id, it.login, it.displayName, it.avatarUrl, true, it.id in savedIds) } +
                    saved.map { OfflineEntry(it.id, it.login, it.displayName, it.avatarUrl, it.id in followedIds, true) }
                )
                .filter { it.id !in liveIds }
                .distinctBy { it.id }
                .map { it.copy(lastLive = lastSeen[it.id] ?: 0L) }
                .sortedWith(compareByDescending<OfflineEntry> { it.lastLive }.thenBy { it.displayName.lowercase() })
            return FollowingFeed(live, offline)
        }
    }
}

/** Following › Activity: what's coming up on followed channels. */
sealed interface ActivityItem {
    val channelId: String
    val login: String
    val name: String
    /** When it starts (epoch ms), for the order. */
    val at: Long

    data class Scheduled(
        override val channelId: String,
        override val login: String,
        override val name: String,
        override val at: Long,
        val endsAt: Long?,
        val title: String,
        val category: String,
        val recurring: Boolean,
        /** The scheduled stream's ID at Twitch: it keeps it when it is moved. */
        val segmentId: String = "",
    ) : ActivityItem

    data class Vacation(
        override val channelId: String,
        override val login: String,
        override val name: String,
        override val at: Long,
        val until: Long,
    ) : ActivityItem
}

object Activity {
    /** How far ahead schedules are shown. */
    const val HORIZON_MS = 7L * 24 * 3600_000
    /** A stream without an end time counts as over this long after it started. */
    private const val ASSUMED_LENGTH_MS = 3L * 3600_000

    /**
     * Upcoming (or running) schedule segments within [HORIZON_MS] of [now], soonest first, and channels on a break,
     * from [schedules]. Cancelled segments are left out.
     */
    fun upcoming(schedules: List<ChannelSchedule>, now: Long): List<ActivityItem> = schedules.flatMap { s ->
        val vacation = s.vacation?.let { v ->
            val start = epochMillis(v.startTime)
            val end = epochMillis(v.endTime)
            if (start != null && end != null && end > now && start <= now + HORIZON_MS) {
                ActivityItem.Vacation(s.broadcasterId, s.broadcasterLogin, s.broadcasterName, start, end)
            } else {
                null
            }
        }
        val segments = s.segments.orEmpty().mapNotNull { seg ->
            val start = epochMillis(seg.startTime) ?: return@mapNotNull null
            val end = seg.endTime?.let(::epochMillis)
            if (seg.canceledUntil != null) return@mapNotNull null
            if ((end ?: (start + ASSUMED_LENGTH_MS)) < now || start > now + HORIZON_MS) return@mapNotNull null
            ActivityItem.Scheduled(
                s.broadcasterId, s.broadcasterLogin, s.broadcasterName, start, end, seg.title,
                seg.category?.name.orEmpty(), seg.isRecurring, seg.id,
            )
        }
        listOfNotNull(vacation) + segments
    }.sortedBy { it.at }

}
