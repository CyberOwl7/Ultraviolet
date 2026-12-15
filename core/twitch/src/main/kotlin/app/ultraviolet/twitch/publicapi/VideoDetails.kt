package app.ultraviolet.twitch.publicapi

import app.ultraviolet.twitch.live.obj
import app.ultraviolet.twitch.str
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull

/** A video's or clip's title, channel and counts: for one opened from a link, where only its ID is known. */
data class VideoDetails(
    val title: String,
    val login: String,
    val displayName: String,
    val avatarUrl: String,
    /** RFC 3339. */
    val createdAt: String,
    val views: Int,
)

/** twitch.tv's GraphQL for [VideoDetails]: `video(id)` (its `owner`) or `clip(slug)` (its `broadcaster`). */
object VideoDetailsGql {
    val VIDEO_QUERY = """
        query VideoDetails(${'$'}id: ID!) {
          video(id: ${'$'}id) { title createdAt viewCount owner { login displayName profileImageURL(width: 70) } }
        }
    """.trimIndent()

    val CLIP_QUERY = """
        query ClipDetails(${'$'}slug: ID!) {
          clip(slug: ${'$'}slug) { title createdAt viewCount broadcaster { login displayName profileImageURL(width: 70) } }
        }
    """.trimIndent()

    /** Null when there's no such video or clip. */
    fun parse(data: JsonObject, clip: Boolean): VideoDetails? {
        val item = data.obj(if (clip) "clip" else "video") ?: return null
        val user = item.obj(if (clip) "broadcaster" else "owner")
        return VideoDetails(
            title = item.str("title").orEmpty(),
            login = user?.str("login").orEmpty(),
            displayName = user?.str("displayName").orEmpty(),
            avatarUrl = user?.str("profileImageURL").orEmpty(),
            createdAt = item.str("createdAt").orEmpty(),
            views = (item["viewCount"] as? JsonPrimitive)?.doubleOrNull?.toInt() ?: 0,
        )
    }
}
