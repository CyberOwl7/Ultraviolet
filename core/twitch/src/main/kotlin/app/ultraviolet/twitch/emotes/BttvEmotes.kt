package app.ultraviolet.twitch.emotes

import app.ultraviolet.twitch.TwitchJson
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.decodeFromJsonElement
import okhttp3.OkHttpClient

/**
 * BetterTTV through its cached v3 API. A channel has its own emotes plus shared ones it picked from others; both
 * count as the channel's.
 *
 * BTTV has no zero-width flag: like Chatterino, a fixed list of its overlay emotes is treated as zero-width.
 * "Modifier" emotes (`h!`, `w!`, ...) change the next emote in BTTV's own extension; they aren't images to show
 * and are left out, so they stay plain text.
 */
class BttvEmotes(
    http: OkHttpClient,
    private val baseUrl: String = "https://api.betterttv.net/3",
    private val cdnUrl: String = "https://cdn.betterttv.net",
) : ConditionalEmoteSource(http) {
    override val provider = EmoteProvider.Bttv

    // BTTV's cached API sends Last-Modified and answers If-Modified-Since with 304 (checked 2026-11-25).

    override fun url(twitchUserId: String?) =
        if (twitchUserId == null) "$baseUrl/cached/emotes/global" else "$baseUrl/cached/users/twitch/$twitchUserId"

    override fun parse(twitchUserId: String?, body: String): List<Emote> {
        if (twitchUserId == null) return TwitchJson.decodeFromString<List<BttvEmote>>(body).mapNotNull { it.toEmote(null) }
        val user = TwitchJson.decodeFromString<BttvUser>(body)
        // A channel's own emotes were made by the channel; shared ones name their maker.
        return user.channelEmotes.mapNotNull { it.toEmote(null) } + user.sharedEmotes.mapNotNull { it.toEmote(it.user?.displayName) }
    }

    /** Emotes in BTTV's documented emote structure (e.g. a WebSocket user's personal emotes), naming their maker. */
    fun parseEmotes(array: JsonArray): List<Emote> =
        TwitchJson.decodeFromJsonElement<List<BttvEmote>>(array).mapNotNull { it.toEmote(it.user?.displayName) }

    private fun BttvEmote.toEmote(maker: String?): Emote? {
        if (modifier || id.isEmpty() || code.isEmpty()) return null
        // Older entries may lack "animated"; their image type says it.
        val animated = animated || imageType == "gif"
        // Without an extension the CDN serves the emote's own type (GIF for animated ones).
        val plain = SCALES.map { "$cdnUrl/emote/$id/$it" }
        return Emote(
            name = code,
            id = id,
            provider = provider,
            animated = animated,
            zeroWidth = code in ZERO_WIDTH,
            width = width.takeIf { it > 0 } ?: DEFAULT_SIZE,
            height = height.takeIf { it > 0 } ?: DEFAULT_SIZE,
            urls = if (animated) SCALES.map { "$cdnUrl/emote/$id/$it.webp" } else plain,
            gifUrls = if (animated) plain else emptyList(),
            creator = maker?.ifBlank { null },
        )
    }

    @Serializable
    private data class BttvUser(val channelEmotes: List<BttvEmote> = emptyList(), val sharedEmotes: List<BttvEmote> = emptyList())

    @Serializable
    private data class BttvEmote(
        val id: String = "",
        val code: String = "",
        val animated: Boolean = false,
        val modifier: Boolean = false,
        val width: Int = 0,
        val height: Int = 0,
        val imageType: String = "",
        /** Set on shared emotes: the BTTV user who made it. */
        val user: BttvUserRef? = null,
    )

    @Serializable
    private data class BttvUserRef(val displayName: String = "")

    companion object {
        private val SCALES = listOf("1x", "2x", "3x")

        /** BTTV only sends a size for emotes that aren't 28×28. */
        private const val DEFAULT_SIZE = 28

        /** BTTV's overlay emotes (the same list Chatterino uses). */
        val ZERO_WIDTH = setOf("IceCold", "SoSnowy", "SantaHat", "TopHat", "ReinDeer", "CandyCane", "cvMask", "cvHazmat")
    }
}
