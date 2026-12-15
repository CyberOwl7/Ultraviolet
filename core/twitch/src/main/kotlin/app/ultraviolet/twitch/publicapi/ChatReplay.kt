package app.ultraviolet.twitch.publicapi

import app.ultraviolet.twitch.chat.ChatMessage
import app.ultraviolet.twitch.chat.Fragment
import app.ultraviolet.twitch.live.obj
import app.ultraviolet.twitch.str
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.intOrNull

/** One message of a video's chat replay: [offsetSeconds] into the video. */
data class ReplayComment(val offsetSeconds: Int, val message: ChatMessage)

/** A page of a video's chat replay, in video order; [cursor] reads on from its end while [hasNext]. */
data class ReplayPage(val comments: List<ReplayComment>, val cursor: String?, val hasNext: Boolean)

/**
 * A channel video's chat replay: the website's `video.comments` GQL (the query Xtra's chat replay sends), read from
 * a point in the video or on from a cursor. Twitch may ask for its integrity check for it (the read then throws).
 */
internal object ChatReplayGql {
    val QUERY = """
        query VideoComments(${'$'}id: ID, ${'$'}after: Cursor, ${'$'}offset: Int) {
          video(id: ${'$'}id) {
            comments(after: ${'$'}after, contentOffsetSeconds: ${'$'}offset) {
              edges {
                cursor
                node {
                  id contentOffsetSeconds createdAt
                  commenter { id login displayName }
                  message { fragments { text emote { emoteID } } userBadges { setID version } userColor }
                }
              }
              pageInfo { hasNextPage }
            }
          }
        }
    """.trimIndent()

    /** A [QUERY] answer as messages of channel [channelId]; null when the video has no comments to give. */
    fun parse(data: JsonObject, channelId: String): ReplayPage? {
        val comments = (data["video"] as? JsonObject)?.obj("comments") ?: return null
        val edges = (comments["edges"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }
        val list = edges.mapNotNull { edge ->
            val node = edge.obj("node") ?: return@mapNotNull null
            val user = node.obj("commenter") ?: return@mapNotNull null
            val login = user.str("login")?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val message = node.obj("message") ?: return@mapNotNull null
            val fragments = (message["fragments"] as? JsonArray).orEmpty().mapNotNull { f ->
                val o = f as? JsonObject ?: return@mapNotNull null
                val text = o.str("text") ?: return@mapNotNull null
                val emoteId = o.obj("emote")?.str("emoteID")?.takeIf { it.isNotBlank() }
                if (emoteId != null) Fragment.Emote(text, emoteId, animated = false) else Fragment.Text(text)
            }
            val text = fragments.joinToString("") { it.text }
            val offset = (node["contentOffsetSeconds"] as? JsonPrimitive)?.intOrNull ?: 0
            ReplayComment(
                offsetSeconds = offset,
                message = ChatMessage(
                    id = node.str("id") ?: "$login:$offset:${text.hashCode()}",
                    channelId = channelId,
                    userId = user.str("id").orEmpty(),
                    login = login,
                    displayName = user.str("displayName")?.takeIf { it.isNotBlank() } ?: login,
                    color = message.str("userColor").orEmpty(),
                    badges = (message["userBadges"] as? JsonArray).orEmpty().mapNotNull { b ->
                        val o = b as? JsonObject ?: return@mapNotNull null
                        val set = o.str("setID")?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                        ChatMessage.Badge(set, o.str("version").orEmpty())
                    },
                    fragments = fragments.ifEmpty { listOf(Fragment.Text(text)) },
                    text = text,
                    messageType = "text",
                    bits = 0,
                    reply = null,
                    sourceChannelId = null,
                    timestamp = node.str("createdAt").orEmpty(),
                ),
            )
        }
        val hasNext = (comments.obj("pageInfo")?.get("hasNextPage") as? JsonPrimitive)?.booleanOrNull == true
        return ReplayPage(list, edges.lastOrNull()?.str("cursor")?.takeIf { it.isNotBlank() }, hasNext)
    }
}
