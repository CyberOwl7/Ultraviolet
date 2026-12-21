package app.ultraviolet.twitch.gql

import app.ultraviolet.twitch.TwitchApiException
import app.ultraviolet.twitch.TwitchJson
import app.ultraviolet.twitch.helix.Stream
import app.ultraviolet.twitch.live.obj
import app.ultraviolet.twitch.playback.PlaybackResolver
import app.ultraviolet.twitch.postGql
import app.ultraviolet.twitch.publicapi.TwitchPublic
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import okhttp3.OkHttpClient

/** Live streams with a tag; [more]: Twitch has more than these (only the first page can be read, see below). */
data class TagStreamsPage(val streams: List<Stream>, val more: Boolean)

/**
 * Live streams with a tag, most viewers first, as twitch.tv's directory shows them when a tag is picked. Helix has no
 * tag filter (`GET /streams` takes none, `GET /search/channels` only matches words), so this reads Twitch's website
 * GraphQL API with the website's public client ID and no login, like [TwitchPublic]. Unofficial: Twitch can change it
 * at any time, so it is isolated here and callers fall back to Helix search.
 *
 * Shape checked against gql.twitch.tv on 2026-11-26 without any login or integrity token:
 * `streams(first, options: { freeformTags: [String!], sort: VIEWER_COUNT })` answers with `edges { node { id
 * createdAt viewersCount previewImageURL freeformTags { name } broadcaster { id login displayName broadcastSettings {
 * title language } } game { id displayName } } }` and `pageInfo { hasNextPage }`. The tag match is case-insensitive
 * ("speedrun" finds "Speedrun"); an unknown tag gives an empty list. Limits seen then: `first` must be 1..30, and a
 * further page (`after: <cursor>`) is refused with `IntegrityCheckFailed` (only Twitch's own website can do that),
 * so this reads the first 30 only.
 *
 * Throws [TwitchApiException] (or an IOException) when Twitch doesn't answer as expected.
 */
class GqlTagStreams(
    private val http: OkHttpClient,
    private val gqlUrl: String = "https://gql.twitch.tv/gql",
    private val clientId: String = PlaybackResolver.WEB_PLAYER_CLIENT_ID,
) {
    suspend fun streams(tag: String, first: Int = PAGE): TagStreamsPage {
        val body = buildJsonObject {
            put("query", QUERY)
            putJsonObject("variables") {
                putJsonArray("tags") { add(JsonPrimitive(tag.trim())) }
                put("first", first.coerceIn(1, PAGE))
            }
        }
        val text = http.postGql(gqlUrl, clientId, body) { _, _ -> "Twitch didn't answer the tag request" }
        return parse(text)
    }

    companion object {
        /** The most Twitch hands out in one answer. */
        const val PAGE = 30

        /** The answer's streams (ones without a broadcaster are left out) and whether Twitch has more. */
        fun parse(text: String): TagStreamsPage {
            val root = TwitchJson.parseToJsonElement(text).jsonObject
            val streams = (root["data"] as? JsonObject)?.obj("streams")
                ?: throw TwitchApiException(200, "Unexpected answer from Twitch")
            val edges = (streams["edges"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }
            // Each stream once: the grid showing them is keyed by stream ID, and a repeated key crashes it.
            val list = edges.mapNotNull { edge -> edge.obj("node")?.let(::stream) }.distinctBy { it.id }
            val more = streams.obj("pageInfo")?.str("hasNextPage") == "true"
            return TagStreamsPage(list, more)
        }

        private fun stream(node: JsonObject): Stream? {
            val id = node.str("id") ?: return null
            val b = node.obj("broadcaster") ?: return null
            val userId = b.str("id") ?: return null
            val login = b.str("login") ?: return null
            val settings = b.obj("broadcastSettings")
            val game = node.obj("game")
            return Stream(
                id = id,
                userId = userId,
                userLogin = login,
                userName = b.str("displayName") ?: login,
                gameId = game?.str("id") ?: "",
                gameName = game?.str("displayName") ?: "",
                title = settings?.str("title") ?: "",
                viewerCount = node["viewersCount"]?.takeUnless { it is JsonNull }?.jsonPrimitive?.intOrNull ?: 0,
                startedAt = node.str("createdAt") ?: "",
                language = settings?.str("language")?.lowercase() ?: "",
                thumbnailUrl = TwitchPublic.thumbnailTemplate(node.str("previewImageURL") ?: ""),
                tags = (node["freeformTags"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonObject)?.str("name") },
            )
        }

        private fun JsonObject.str(key: String): String? =
            (this[key] as? JsonPrimitive)?.takeUnless { it is JsonNull }?.contentOrNull

        private val QUERY = """
            query TagStreams(${'$'}tags: [String!], ${'$'}first: Int) {
              streams(first: ${'$'}first, options: { freeformTags: ${'$'}tags, sort: VIEWER_COUNT }) {
                edges { node {
                  id createdAt viewersCount previewImageURL freeformTags { name }
                  broadcaster { id login displayName broadcastSettings { title language } }
                  game { id displayName }
                } }
                pageInfo { hasNextPage }
              }
            }
        """.trimIndent()
    }
}
