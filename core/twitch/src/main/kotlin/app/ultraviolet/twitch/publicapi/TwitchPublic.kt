package app.ultraviolet.twitch.publicapi

import app.ultraviolet.twitch.TwitchApiException
import app.ultraviolet.twitch.TwitchJson
import app.ultraviolet.twitch.helix.BadgeSet
import app.ultraviolet.twitch.helix.Stream
import app.ultraviolet.twitch.helix.User
import app.ultraviolet.twitch.live.obj
import app.ultraviolet.twitch.playback.PlaybackResolver
import app.ultraviolet.twitch.postGql
import app.ultraviolet.twitch.str
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import okhttp3.OkHttpClient

/**
 * Public channel data without a Twitch account, for guest mode: who a channel is, whether it's live, the top
 * streams and chat badges. Uses Twitch's internal GraphQL endpoint with the web site's public client ID, as the
 * playback request does (see PlaybackResolver); the official Helix API needs a login. Not an official API: Twitch
 * can change it at any time, so all of it is in this file. Results come as the Helix models the rest of the app uses.
 */
class TwitchPublic(
    private val http: OkHttpClient,
    private val gqlUrl: String = "https://gql.twitch.tv/gql",
    private val clientId: String = PlaybackResolver.WEB_PLAYER_CLIENT_ID,
) {
    /** The channels (with their live stream, if any) for [logins] or [ids]; unknown ones are left out. */
    suspend fun channels(logins: List<String> = emptyList(), ids: List<String> = emptyList()): List<PublicChannel> {
        if (logins.isEmpty() && ids.isEmpty()) return emptyList()
        return (logins.chunked(MAX_BATCH).map { it to emptyList<String>() } + ids.chunked(MAX_BATCH).map { emptyList<String>() to it })
            .flatMap { (l, i) ->
                val data = query(USERS_QUERY) {
                    if (l.isNotEmpty()) putJsonArray("logins") { l.forEach { add(JsonPrimitive(it.lowercase())) } }
                    if (i.isNotEmpty()) putJsonArray("ids") { i.forEach { add(JsonPrimitive(it)) } }
                }
                (data["users"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonObject)?.let(::channel) }
            }
    }

    suspend fun channel(login: String): PublicChannel? = channels(logins = listOf(login)).firstOrNull()

    /** Follower count and Partner/Affiliate status by channel ID; unknown channels are left out. */
    suspend fun stats(ids: List<String>): Map<String, ChannelStats> = ids.chunked(MAX_BATCH).flatMap { batch ->
        val data = query(STATS_QUERY) { putJsonArray("ids") { batch.forEach { add(JsonPrimitive(it)) } } }
        val users = data["users"] as? JsonArray ?: throw TwitchApiException(200, "Unexpected answer from Twitch")
        users.mapNotNull { e ->
            val u = e as? JsonObject ?: return@mapNotNull null
            val roles = u.obj("roles")
            (u.str("id") ?: return@mapNotNull null) to ChannelStats(
                followers = (u.obj("followers")?.get("totalCount") as? JsonPrimitive)?.intOrNull,
                partner = (roles?.get("isPartner") as? JsonPrimitive)?.booleanOrNull == true,
                affiliate = (roles?.get("isAffiliate") as? JsonPrimitive)?.booleanOrNull == true,
            )
        }
    }.toMap()

    /** The most watched live streams right now. */
    suspend fun topStreams(first: Int = 30): List<Stream> {
        val data = query(TOP_STREAMS_QUERY) { put("first", first) }
        val edges = (data["streams"] as? JsonObject)?.get("edges") as? JsonArray
        return edges.orEmpty().mapNotNull { edge ->
            val node = (edge as? JsonObject)?.obj("node") ?: return@mapNotNull null
            val broadcaster = node.obj("broadcaster") ?: return@mapNotNull null
            stream(node, user(broadcaster) ?: return@mapNotNull null, broadcaster.obj("broadcastSettings")?.str("title"))
        }
    }

    /** Twitch's global chat badges and [login]'s own (subscriber, bits), in Helix's shape. */
    suspend fun badges(login: String): List<BadgeSet> {
        val data = query(BADGES_QUERY) { put("login", login.lowercase()) }
        val global = (data["badges"] as? JsonArray).orEmpty()
        val channel = (data["user"] as? JsonObject)?.get("broadcastBadges") as? JsonArray
        // Channel badges replace global ones of the same set and version: listed last, they win in the map.
        return (global + channel.orEmpty())
            .mapNotNull { it as? JsonObject }
            .mapNotNull { b ->
                val set = b.str("setID") ?: return@mapNotNull null
                val version = b.str("version") ?: return@mapNotNull null
                set to BadgeSet.BadgeVersion(id = version, imageUrl2x = b.str("imageURL") ?: "", title = b.str("title") ?: "")
            }
            .groupBy({ it.first }, { it.second })
            .map { (set, versions) -> BadgeSet(set, versions.associateBy { it.id }.values.toList()) }
    }

    private fun channel(u: JsonObject): PublicChannel? {
        val user = user(u) ?: return null
        val stream = u.obj("stream")?.let { stream(it, user, u.obj("broadcastSettings")?.str("title")) }
        return PublicChannel(user, stream)
    }

    private fun user(u: JsonObject): User? {
        val id = u.str("id") ?: return null
        val login = u.str("login") ?: return null
        return User(
            id = id,
            login = login,
            displayName = u.str("displayName") ?: login,
            profileImageUrl = u.str("profileImageURL") ?: "",
            description = u.str("description") ?: "",
            createdAt = u.str("createdAt") ?: "",
        )
    }

    private fun stream(s: JsonObject, user: User, title: String?): Stream? {
        val id = s.str("id") ?: return null
        val game = s.obj("game")
        return Stream(
            id = id,
            userId = user.id,
            userLogin = user.login,
            userName = user.displayName,
            gameId = game?.str("id") ?: "",
            gameName = game?.str("displayName") ?: "",
            title = title ?: "",
            viewerCount = s["viewersCount"]?.jsonPrimitive?.intOrNull ?: 0,
            startedAt = s.str("createdAt") ?: "",
            thumbnailUrl = thumbnailTemplate(s.str("previewImageURL") ?: ""),
        )
    }

    private suspend fun query(query: String, variables: JsonObjectBuilder.() -> Unit): JsonObject {
        val body = buildJsonObject {
            put("query", query)
            putJsonObject("variables", variables)
        }
        val text = http.postGql(gqlUrl, clientId, body) { _, _ -> "Twitch didn't answer the channel request" }
        val root = TwitchJson.parseToJsonElement(text).jsonObject
        return root["data"] as? JsonObject ?: throw TwitchApiException(200, "Unexpected answer from Twitch")
    }

    companion object {
        private const val MAX_BATCH = 100

        /** Twitch's preview URLs end in "-440x248.jpg"; Helix's have "{width}x{height}" there instead. */
        fun thumbnailTemplate(url: String): String = url.replace(THUMBNAIL_SIZE, "-{width}x{height}$1")
        private val THUMBNAIL_SIZE = Regex("""-\d+x\d+(\.\w+)$""")

        private val USERS_QUERY = """
            query Users(${'$'}logins: [String!], ${'$'}ids: [ID!]) {
              users(logins: ${'$'}logins, ids: ${'$'}ids) {
                id login displayName description createdAt profileImageURL(width: 300)
                broadcastSettings { title }
                stream { id createdAt viewersCount previewImageURL game { id displayName } }
              }
            }
        """.trimIndent()

        private val STATS_QUERY = """
            query ChannelStats(${'$'}ids: [ID!]) {
              users(ids: ${'$'}ids) { id followers { totalCount } roles { isAffiliate isPartner } }
            }
        """.trimIndent()

        private val TOP_STREAMS_QUERY = """
            query TopStreams(${'$'}first: Int) {
              streams(first: ${'$'}first) {
                edges { node {
                  id createdAt viewersCount previewImageURL game { id displayName }
                  broadcaster { id login displayName profileImageURL(width: 300) broadcastSettings { title } }
                } }
              }
            }
        """.trimIndent()

        private val BADGES_QUERY = """
            query Badges(${'$'}login: String) {
              badges { setID version title imageURL(size: DOUBLE) }
              user(login: ${'$'}login) { broadcastBadges { setID version title imageURL(size: DOUBLE) } }
            }
        """.trimIndent()
    }
}

/** A channel and, while it's live, its stream. */
data class PublicChannel(val user: User, val stream: Stream?)

/** How big a channel is: its followers (null when Twitch doesn't say) and whether it is a Partner (verified) or Affiliate. */
data class ChannelStats(val followers: Int?, val partner: Boolean, val affiliate: Boolean)
