package app.ultraviolet.twitch.helix

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

// Browsing and following: top categories, streams per category, followed channels, archive videos.
// (Category search and the Category model live in HelixStreamManager.kt.)
// Extension functions so this area doesn't edit HelixClient itself (see HelixClient's "Plumbing" note).

/** A channel the user follows, from `GET /channels/followed`. */
@Serializable
data class FollowedChannel(
    @SerialName("broadcaster_id") val broadcasterId: String,
    @SerialName("broadcaster_login") val broadcasterLogin: String,
    @SerialName("broadcaster_name") val broadcasterName: String,
    @SerialName("followed_at") val followedAt: String = "",
)

/** A video (past broadcast, highlight or upload), from `GET /videos`. Only the fields this app reads. */
@Serializable
data class Video(
    val id: String,
    @SerialName("user_id") val userId: String = "",
    @SerialName("created_at") val createdAt: String = "",
    @SerialName("published_at") val publishedAt: String = "",
    val type: String = "",
    val title: String = "",
    val url: String = "",
    /** With "%{width}" and "%{height}" to fill in; empty while a past broadcast is still being recorded. */
    @SerialName("thumbnail_url") val thumbnailUrl: String = "",
    @SerialName("view_count") val viewCount: Int = 0,
    /** Twitch's form, e.g. "3h8m33s". */
    val duration: String = "",
    /** The stream a past broadcast recorded; null for other kinds of video. */
    @SerialName("stream_id") val streamId: String? = null,
)

/** The most watched categories right now. `GET /games/top`. */
suspend fun HelixClient.getTopGames(first: Int = 30, after: String? = null): HelixPage<Category> =
    get("games/top") {
        addQueryParameter("first", first.coerceIn(1, 100).toString())
        after?.let { addQueryParameter("after", it) }
    }

/** Live streams in any of [gameIds] (up to 100), most viewers first. `GET /streams?game_id=`. */
suspend fun HelixClient.getStreamsByGames(gameIds: List<String>, first: Int = 30, after: String? = null): HelixPage<Stream> =
    get("streams") {
        gameIds.take(100).forEach { addQueryParameter("game_id", it) }
        addQueryParameter("first", first.coerceIn(1, 100).toString())
        after?.let { addQueryParameter("after", it) }
    }

/**
 * Channels [userId] follows, newest follow first; with [broadcasterId], only that channel (empty when not followed).
 * `GET /channels/followed`, scope `user:read:follows`.
 */
suspend fun HelixClient.getFollowedChannels(
    userId: String,
    after: String? = null,
    broadcasterId: String? = null,
): HelixPage<FollowedChannel> =
    get("channels/followed") {
        addQueryParameter("user_id", userId)
        broadcasterId?.let { addQueryParameter("broadcaster_id", it) }
        addQueryParameter("first", "100")
        after?.let { addQueryParameter("after", it) }
    }

/** Every channel [userId] follows (all pages, at most [max]). */
suspend fun HelixClient.getAllFollowedChannels(userId: String, max: Int = 3000): List<FollowedChannel> =
    allPages(max) { getFollowedChannels(userId, it) }

/** Whether [userId] follows [broadcasterId]. */
suspend fun HelixClient.isFollowing(userId: String, broadcasterId: String): Boolean =
    getFollowedChannels(userId, broadcasterId = broadcasterId).data.any { it.broadcasterId == broadcasterId }

/**
 * When [userId] last streamed with past broadcasts (VODs) on: the newest archive video's creation time (ISO 8601),
 * or null when there is none (never streamed, VODs off, or all deleted). `GET /videos?type=archive&first=1`.
 */
suspend fun HelixClient.latestArchiveDate(userId: String): String? =
    get<HelixPage<Video>>("videos") {
        addQueryParameter("user_id", userId)
        addQueryParameter("type", "archive")
        addQueryParameter("sort", "time")
        addQueryParameter("first", "1")
    }.data.firstOrNull()?.createdAt?.ifBlank { null }

/** One planned stream from a channel's schedule. Times are ISO-8601 (UTC); [canceledUntil] is set when skipped. */
@Serializable
data class ScheduleSegment(
    val id: String,
    @SerialName("start_time") val startTime: String = "",
    @SerialName("end_time") val endTime: String? = null,
    val title: String = "",
    @SerialName("canceled_until") val canceledUntil: String? = null,
    val category: ScheduleCategory? = null,
    @SerialName("is_recurring") val isRecurring: Boolean = false,
)

@Serializable
data class ScheduleCategory(val id: String = "", val name: String = "")

@Serializable
data class ScheduleVacation(@SerialName("start_time") val startTime: String = "", @SerialName("end_time") val endTime: String = "")

/** A channel's stream schedule, from `GET /schedule`. */
@Serializable
data class ChannelSchedule(
    val segments: List<ScheduleSegment>? = null,
    @SerialName("broadcaster_id") val broadcasterId: String = "",
    @SerialName("broadcaster_name") val broadcasterName: String = "",
    @SerialName("broadcaster_login") val broadcasterLogin: String = "",
    val vacation: ScheduleVacation? = null,
)

@Serializable
private data class ScheduleResponse(val data: ChannelSchedule? = null)

/** The next [first] segments of [broadcasterId]'s schedule; null when the channel has none (Twitch answers 404). */
suspend fun HelixClient.getSchedule(broadcasterId: String, first: Int = 5): ChannelSchedule? = try {
    get<ScheduleResponse>("schedule") {
        addQueryParameter("broadcaster_id", broadcasterId)
        addQueryParameter("first", first.coerceIn(1, 25).toString())
    }.data
} catch (e: app.ultraviolet.twitch.TwitchApiException) {
    if (e.status == 404) null else throw e
}

/**
 * One page of [userId]'s videos, newest first: [type] "all", "archive" (past broadcasts), "highlight" or "upload".
 * `GET /videos`.
 */
suspend fun HelixClient.getVideos(userId: String, type: String = "all", first: Int = 20, after: String? = null): HelixPage<Video> =
    get("videos") {
        addQueryParameter("user_id", userId)
        addQueryParameter("type", type)
        addQueryParameter("sort", "time")
        addQueryParameter("first", first.coerceIn(1, 100).toString())
        after?.let { addQueryParameter("after", it) }
    }

/**
 * One page of [broadcasterId]'s clips, most viewed first: made since [startedAt] (RFC 3339; null for all time), and
 * until [endedAt] when given. `GET /clips`.
 */
suspend fun HelixClient.getChannelClips(
    broadcasterId: String,
    startedAt: String? = null,
    first: Int = 20,
    after: String? = null,
    endedAt: String? = null,
): HelixPage<Clip> =
    get("clips") {
        addQueryParameter("broadcaster_id", broadcasterId)
        startedAt?.let { addQueryParameter("started_at", it) }
        endedAt?.let { addQueryParameter("ended_at", it) }
        addQueryParameter("first", first.coerceIn(1, 100).toString())
        after?.let { addQueryParameter("after", it) }
    }
