package app.ultraviolet.twitch.gql

import app.ultraviolet.twitch.helix.Clip
import app.ultraviolet.twitch.playback.PlaybackResolver
import app.ultraviolet.twitch.gqlData
import app.ultraviolet.twitch.postGql
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.put
import okhttp3.OkHttpClient

/** What a clip card under a chat message shows. */
data class ClipInfo(
    val slug: String,
    val title: String,
    val durationSeconds: Double,
    val thumbnailUrl: String,
    /** Who made the clip. */
    val creator: String,
    /** Whose stream it is from. */
    val broadcaster: String,
    val views: Int,
    val url: String,
) {
    companion object {
        /** From Helix `GET /clips?id=` (the clip's ID is its slug). */
        fun of(c: Clip): ClipInfo = ClipInfo(
            slug = c.id,
            title = c.title,
            durationSeconds = c.duration,
            thumbnailUrl = c.thumbnailUrl,
            creator = c.creatorName,
            broadcaster = c.broadcasterName,
            views = c.viewCount,
            url = c.url.ifBlank { ClipLinks.url(c.id) },
        )
    }
}

/**
 * Clip links in chat text: `clips.twitch.tv/<slug>`, `clips.twitch.tv/embed?clip=<slug>` and
 * `(www.|m.)twitch.tv/<channel>/clip/<slug>`, with or without `https://`. Slugs are letters, digits, `-` and `_`
 * (newer ones end in `-<random>`).
 */
object ClipLinks {
    private val CLIPS_HOST = Regex("""(?:https?://)?clips\.twitch\.tv/(?:embed\?(?:[^\s#]*&)?clip=)?([A-Za-z0-9_-]{4,100})""", RegexOption.IGNORE_CASE)
    private val CHANNEL_CLIP = Regex("""(?:https?://)?(?:www\.|m\.)?twitch\.tv/[A-Za-z0-9_]{1,25}/clip/([A-Za-z0-9_-]{4,100})""", RegexOption.IGNORE_CASE)

    /** Paths on clips.twitch.tv that aren't clips. */
    private val NOT_CLIPS = setOf("embed", "create", "api", "login", "logout")

    /** The clip slugs in [text], in order, without repeats (at most [max]). */
    fun slugs(text: String, max: Int = 3): List<String> {
        if (!text.contains("twitch.tv", ignoreCase = true)) return emptyList()
        val found = (CLIPS_HOST.findAll(text) + CHANNEL_CLIP.findAll(text))
            .sortedBy { it.range.first }
            .map { it.groupValues[1] }
            .filter { it.lowercase() !in NOT_CLIPS }
        return found.distinct().take(max).toList()
    }

    fun url(slug: String) = "https://clips.twitch.tv/$slug"
}

/**
 * Clip details from Twitch's website GraphQL API (`clip(slug:)`), anonymous and read-only, for viewers without a
 * Helix login (Helix's `GET /clips` needs a token). Not an official API; the exact query below was checked against
 * gql.twitch.tv on 2026-11-26 without a login: a real slug answered with title, `durationSeconds`, `viewCount`,
 * `thumbnailURL`, `url`, `curator.displayName` and `broadcaster.displayName`; an unknown slug gives `clip: null`.
 */
class ClipGql(
    private val http: OkHttpClient,
    private val gqlUrl: String = "https://gql.twitch.tv/gql",
    private val clientId: String = PlaybackResolver.WEB_PLAYER_CLIENT_ID,
) {
    /** The clip [slug], or null when Twitch doesn't know it. Throws when Twitch can't be asked. */
    suspend fun clip(slug: String): ClipInfo? {
        val body = buildJsonObject {
            put("query", QUERY)
            put("variables", buildJsonObject { put("slug", slug) })
        }
        val text = http.postGql(gqlUrl, clientId, body)
        return parse(text)
    }

    companion object {
        val QUERY = """
            query ClipCard(${'$'}slug: ID!) {
              clip(slug: ${'$'}slug) {
                slug title durationSeconds viewCount url
                thumbnailURL(width: 480, height: 272)
                curator { displayName }
                broadcaster { displayName }
              }
            }
        """.trimIndent()

        /** Reads the answer; null when there is no such clip. Throws on an answer without data. */
        fun parse(text: String): ClipInfo? {
            val data = gqlData(text)
            val clip = data["clip"] as? JsonObject ?: return null
            val slug = clip.str("slug") ?: return null
            return ClipInfo(
                slug = slug,
                title = clip.str("title").orEmpty(),
                durationSeconds = (clip["durationSeconds"] as? JsonPrimitive)?.doubleOrNull ?: 0.0,
                thumbnailUrl = clip.str("thumbnailURL").orEmpty(),
                creator = (clip["curator"] as? JsonObject)?.str("displayName").orEmpty(),
                broadcaster = (clip["broadcaster"] as? JsonObject)?.str("displayName").orEmpty(),
                views = (clip["viewCount"] as? JsonPrimitive)?.doubleOrNull?.toInt() ?: 0,
                url = clip.str("url")?.ifBlank { null } ?: ClipLinks.url(slug),
            )
        }

        private fun JsonObject.str(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull
    }
}
