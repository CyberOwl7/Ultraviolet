package app.ultraviolet.twitch.emotes

import app.ultraviolet.twitch.TwitchJson
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import okhttp3.OkHttpClient

/**
 * FrankerFaceZ through its v1 API.
 *
 * The global response also carries sets that only certain users may use (listed under `users`); only the sets in
 * `default_sets` are for everyone. Image URLs come per scale ("1", "2", "4"); animated emotes have a second map of
 * animated WebP URLs, and the same URL with ".gif" is a GIF. Modifier emotes (ffzW, ffzHyper, ...) transform the
 * previous emote in FFZ's extension and are left out.
 */
class FfzEmotes(
    http: OkHttpClient,
    private val baseUrl: String = "https://api.frankerfacez.com/v1",
) : ConditionalEmoteSource(http) {
    override val provider = EmoteProvider.Ffz

    // FFZ's API sends an ETag and answers If-None-Match with 304 (checked 2026-11-25).

    override fun url(twitchUserId: String?) = if (twitchUserId == null) "$baseUrl/set/global" else "$baseUrl/room/id/$twitchUserId"

    override fun parse(twitchUserId: String?, body: String): List<Emote> {
        if (twitchUserId == null) {
            val global = TwitchJson.decodeFromString<FfzGlobal>(body)
            return global.defaultSets.flatMap { id -> global.sets[id.toString()]?.emoticons.orEmpty() }.mapNotNull { it.toEmote() }
        }
        return TwitchJson.decodeFromString<FfzRoom>(body).sets.values.flatMap { it.emoticons }.mapNotNull { it.toEmote() }
    }

    private fun FfzEmote.toEmote(): Emote? {
        if (modifier || name.isEmpty()) return null
        val still = pick(urls) ?: return null
        val moving = (animated as? JsonObject)?.mapNotNull { (k, v) -> (v as? JsonPrimitive)?.contentOrNull?.let { k to it } }?.toMap()?.let(::pick)
        return Emote(
            name = name,
            id = id.toString(),
            provider = provider,
            animated = moving != null,
            zeroWidth = false,
            width = width,
            height = height,
            urls = moving ?: still,
            gifUrls = moving?.map { "$it.gif" }.orEmpty(),
            creator = (artist ?: owner)?.displayName?.ifBlank { null },
        )
    }

    /** 1x, 2x and the largest there is (4x, else 2x, else 1x). */
    private fun pick(byScale: Map<String, String>): List<String>? {
        val one = byScale["1"] ?: return null
        val two = byScale["2"] ?: one
        val big = byScale["4"] ?: byScale["3"] ?: two
        return listOf(one, two, big).map(::absolute)
    }

    @Serializable
    private data class FfzGlobal(
        @SerialName("default_sets") val defaultSets: List<Long> = emptyList(),
        val sets: Map<String, FfzSet> = emptyMap(),
    )

    @Serializable
    private data class FfzRoom(val sets: Map<String, FfzSet> = emptyMap())

    @Serializable
    private data class FfzSet(val emoticons: List<FfzEmote> = emptyList())

    @Serializable
    private data class FfzEmote(
        val id: Long,
        val name: String = "",
        val width: Int = 0,
        val height: Int = 0,
        val modifier: Boolean = false,
        val urls: Map<String, String> = emptyMap(),
        /** A map like [urls] for animated emotes; kept loose so an unexpected shape can't fail the whole set. */
        val animated: JsonElement? = null,
        val owner: FfzUser? = null,
        /** Set when someone other than the uploader drew it. */
        val artist: FfzUser? = null,
    )

    @Serializable
    private data class FfzUser(@SerialName("display_name") val displayName: String = "")
}
