package app.ultraviolet.twitch.publicapi

import app.ultraviolet.twitch.live.obj
import app.ultraviolet.twitch.str
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.intOrNull

/**
 * What a channel's page shows that Twitch's API doesn't have (or not without being the channel's mod): the banner,
 * follower count, last broadcast, social links, about panels and team, plus the basics and the stream if live.
 * Twitch's website GQL ([ViewerGql.channelProfile]); the fields are the ones Xtra's channel page reads.
 */
data class ChannelProfile(
    val id: String,
    val login: String,
    val displayName: String,
    val description: String,
    val profileImageUrl: String?,
    val bannerUrl: String?,
    /** RFC 3339. */
    val createdAt: String?,
    val followers: Int?,
    /** When the last stream started (RFC 3339); null when never or Twitch doesn't say. */
    val lastBroadcastAt: String?,
    val partner: Boolean,
    val affiliate: Boolean,
    /** The stream, when live. */
    val live: Live?,
    val socials: List<SocialLink>,
    /** The about panels (extension panels left out: they're web pages). */
    val panels: List<Panel>,
    val team: String?,
) {
    data class Live(val title: String, val game: String?, val viewers: Int, val startedAt: String?)
    data class SocialLink(val title: String, val url: String)
    /** One about panel: an image (linked to [linkUrl] if set), a title and Markdown text; any of them may be missing. */
    data class Panel(val title: String?, val imageUrl: String?, val linkUrl: String?, val description: String?)

    /** A live channel Twitch suggests on this one's page ([ViewerGql.channelSuggestions]). */
    data class Suggestion(
        val login: String,
        val displayName: String,
        val profileImageUrl: String?,
        val title: String,
        val game: String?,
        val viewers: Int,
    )
}

internal object ChannelProfileGql {
    const val SIDE_NAV = "SideNav"
    const val SIDE_NAV_HASH = "b9660765905e84e7b6a1ed18937b49ef0569e9b2a1c8f7a40a1bf289fbe2ced6"

    /** The side bar's "similar streamers" shelf of a SideNav answer (the first shelf with "similar" in its id). */
    fun suggestions(data: JsonObject): List<ChannelProfile.Suggestion> {
        val shelves = (data.obj("sideNav")?.obj("sections")?.get("edges") as? JsonArray).orEmpty()
            .mapNotNull { (it as? JsonObject)?.obj("node") }
        val similar = shelves.firstOrNull { it.str("id")?.contains("similar", ignoreCase = true) == true } ?: return emptyList()
        return (similar.obj("content")?.get("edges") as? JsonArray).orEmpty().mapNotNull { e ->
            val node = (e as? JsonObject)?.obj("node") ?: return@mapNotNull null
            val b = node.obj("broadcaster") ?: return@mapNotNull null
            val login = b.str("login")?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            ChannelProfile.Suggestion(
                login = login,
                displayName = b.str("displayName")?.takeIf { it.isNotBlank() } ?: login,
                profileImageUrl = b.str("profileImageURL")?.takeIf { it.isNotBlank() },
                title = b.obj("broadcastSettings")?.str("title").orEmpty(),
                game = node.obj("game")?.str("displayName")?.takeIf { it.isNotBlank() },
                viewers = (node["viewersCount"] as? JsonPrimitive)?.intOrNull ?: 0,
            )
        }.distinctBy { it.login.lowercase() }
    }

    val QUERY = """
        query ChannelProfile(${'$'}login: String!) {
          user(login: ${'$'}login, lookupType: ALL) {
            id login displayName description createdAt bannerImageURL profileImageURL(width: 300)
            followers { totalCount }
            lastBroadcast { startedAt }
            roles { isAffiliate isPartner }
            stream { id title viewersCount createdAt game { displayName } }
            channel { socialMedias { title url } }
            panels(hideExtensions: true) { ... on DefaultPanel { title description imageURL linkURL } }
            primaryTeam { displayName }
          }
        }
    """.trimIndent()

    /** The `user` of a [QUERY] answer; null when there's no such channel. */
    fun parse(data: JsonObject): ChannelProfile? {
        val u = data["user"] as? JsonObject ?: return null
        val id = u.str("id")?.takeIf { it.isNotEmpty() } ?: return null
        val stream = u.obj("stream")
        val roles = u.obj("roles")
        return ChannelProfile(
            id = id,
            login = u.str("login").orEmpty(),
            displayName = u.str("displayName").orEmpty(),
            description = u.str("description").orEmpty().trim(),
            profileImageUrl = u.str("profileImageURL")?.takeIf { it.isNotBlank() },
            bannerUrl = u.str("bannerImageURL")?.takeIf { it.isNotBlank() },
            createdAt = u.str("createdAt")?.takeIf { it.isNotBlank() },
            followers = (u.obj("followers")?.get("totalCount") as? JsonPrimitive)?.intOrNull,
            lastBroadcastAt = u.obj("lastBroadcast")?.str("startedAt")?.takeIf { it.isNotBlank() },
            partner = (roles?.get("isPartner") as? JsonPrimitive)?.booleanOrNull == true,
            affiliate = (roles?.get("isAffiliate") as? JsonPrimitive)?.booleanOrNull == true,
            live = stream?.takeIf { it.str("id") != null }?.let { s ->
                ChannelProfile.Live(
                    title = s.str("title").orEmpty(),
                    game = s.obj("game")?.str("displayName")?.takeIf { it.isNotBlank() },
                    viewers = (s["viewersCount"] as? JsonPrimitive)?.intOrNull ?: 0,
                    startedAt = s.str("createdAt"),
                )
            },
            socials = (u.obj("channel")?.get("socialMedias") as? JsonArray).orEmpty().mapNotNull { e ->
                val o = e as? JsonObject ?: return@mapNotNull null
                val url = o.str("url")?.takeIf { it.startsWith("http") } ?: return@mapNotNull null
                ChannelProfile.SocialLink(o.str("title")?.takeIf { it.isNotBlank() } ?: url, url)
            },
            panels = (u["panels"] as? JsonArray).orEmpty().mapNotNull { e ->
                val o = e as? JsonObject ?: return@mapNotNull null
                val panel = ChannelProfile.Panel(
                    title = o.str("title")?.takeIf { it.isNotBlank() },
                    imageUrl = o.str("imageURL")?.takeIf { it.isNotBlank() },
                    linkUrl = o.str("linkURL")?.takeIf { it.isNotBlank() },
                    description = o.str("description")?.takeIf { it.isNotBlank() },
                )
                panel.takeIf { it.title != null || it.imageUrl != null || it.description != null }
            },
            team = u.obj("primaryTeam")?.str("displayName")?.takeIf { it.isNotBlank() },
        )
    }
}
