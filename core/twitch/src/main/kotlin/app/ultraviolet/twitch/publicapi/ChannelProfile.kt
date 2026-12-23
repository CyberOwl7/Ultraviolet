package app.ultraviolet.twitch.publicapi

import app.ultraviolet.twitch.live.bool
import app.ultraviolet.twitch.live.int
import app.ultraviolet.twitch.obj
import app.ultraviolet.twitch.objects
import app.ultraviolet.twitch.str
import kotlinx.serialization.json.JsonObject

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
        val shelves = data.obj("sideNav")?.obj("sections")?.objects("edges").orEmpty().mapNotNull { it.obj("node") }
        val similar = shelves.firstOrNull { it.str("id")?.contains("similar", ignoreCase = true) == true } ?: return emptyList()
        return similar.obj("content")?.objects("edges").orEmpty().mapNotNull { edge ->
            val node = edge.obj("node") ?: return@mapNotNull null
            val b = node.obj("broadcaster") ?: return@mapNotNull null
            val login = b.text("login") ?: return@mapNotNull null
            ChannelProfile.Suggestion(
                login = login,
                displayName = b.text("displayName") ?: login,
                profileImageUrl = b.text("profileImageURL"),
                title = b.obj("broadcastSettings")?.str("title").orEmpty(),
                game = node.obj("game")?.text("displayName"),
                viewers = node.int("viewersCount") ?: 0,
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
        val u = data.obj("user") ?: return null
        val id = u.str("id")?.takeIf { it.isNotEmpty() } ?: return null
        val stream = u.obj("stream")
        val roles = u.obj("roles")
        return ChannelProfile(
            id = id,
            login = u.str("login").orEmpty(),
            displayName = u.str("displayName").orEmpty(),
            description = u.str("description").orEmpty().trim(),
            profileImageUrl = u.text("profileImageURL"),
            bannerUrl = u.text("bannerImageURL"),
            createdAt = u.text("createdAt"),
            followers = u.obj("followers")?.int("totalCount"),
            lastBroadcastAt = u.obj("lastBroadcast")?.text("startedAt"),
            partner = roles?.bool("isPartner") == true,
            affiliate = roles?.bool("isAffiliate") == true,
            live = stream?.takeIf { it.str("id") != null }?.let { s ->
                ChannelProfile.Live(
                    title = s.str("title").orEmpty(),
                    game = s.obj("game")?.text("displayName"),
                    viewers = s.int("viewersCount") ?: 0,
                    startedAt = s.str("createdAt"),
                )
            },
            socials = u.obj("channel")?.objects("socialMedias").orEmpty().mapNotNull { o ->
                val url = o.str("url")?.takeIf { it.startsWith("http") } ?: return@mapNotNull null
                ChannelProfile.SocialLink(o.text("title") ?: url, url)
            },
            panels = u.objects("panels").map { o ->
                ChannelProfile.Panel(
                    title = o.text("title"),
                    imageUrl = o.text("imageURL"),
                    linkUrl = o.text("linkURL"),
                    description = o.text("description"),
                )
            }.filter { it.title != null || it.imageUrl != null || it.description != null },
            team = u.obj("primaryTeam")?.text("displayName"),
        )
    }

    /** [str], with a blank text counting as none. */
    private fun JsonObject.text(key: String): String? = str(key)?.takeIf { it.isNotBlank() }
}
