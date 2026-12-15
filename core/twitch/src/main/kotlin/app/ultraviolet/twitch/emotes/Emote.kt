package app.ultraviolet.twitch.emotes

import kotlinx.serialization.Serializable
import java.io.IOException

/** Where an emote comes from. The order of the third-party ones is their precedence (see [EmoteIndex]). */
enum class EmoteProvider(val label: String) {
    Twitch("Twitch"),
    SevenTv("7TV"),
    Bttv("BTTV"),
    Ffz("FFZ"),
}

/**
 * One emote from any provider, in a single shape so chat, the picker and autocomplete don't care where it came from.
 *
 * [width] and [height] are the 1x image's size in pixels (0 when the provider doesn't say; then it's square): wide
 * emotes are common on 7TV/BTTV/FFZ and must keep their aspect ratio inline.
 *
 * Serializable so emote sets can be kept on disk between launches (see [EmoteSetStore]).
 */
@Serializable
data class Emote(
    val name: String,
    val id: String,
    val provider: EmoteProvider,
    val animated: Boolean,
    /** Drawn on top of the emote before it (7TV's zero-width flag, BTTV's known overlay emotes). */
    val zeroWidth: Boolean,
    val width: Int,
    val height: Int,
    /** Image URLs for the 1x, 2x and largest (3x/4x) sizes; animated WebP where the provider offers it. */
    val urls: List<String>,
    /**
     * GIF versions of [urls] for animated emotes: Android only animates WebP from 9 (API 28) on; before that the
     * app's GIF decoder needs GIFs. Empty when [urls] already work everywhere (static images, Twitch's GIFs).
     */
    val gifUrls: List<String> = emptyList(),
    /** Twitch emotes: the ID of the channel that owns it; null for Twitch's global emotes and for third-party ones. */
    val ownerId: String? = null,
    /**
     * Twitch emotes: Twitch's `emote_type` ("subscriptions", "bitstier", "follower", "globals", "smilies", "hypetrain",
     * "rewards", "limitedtime", "prime", "turbo", "channelpoints", "twofactor", "owl2019", "none"); empty when unknown
     * and for third-party emotes (whether those are a channel's or global depends on the set they're in).
     */
    val type: String = "",
    /** Twitch subscription emotes: the tier that unlocks it ("1000", "2000", "3000"); empty otherwise. */
    val tier: String = "",
    /** Third-party emotes: who made it, as the service names them (7TV/BTTV/FFZ owner); null when not given. */
    val creator: String? = null,
) {
    /** Unique across providers: "<provider>:<id>" (names aren't: two services can have the same name). */
    val key: String get() = "${provider.name}:$id"

    /** Width / height, clamped so a broken size can't make an emote absurdly wide or thin. */
    val aspectRatio: Float
        get() = if (width > 0 && height > 0) (width.toFloat() / height).coerceIn(0.25f, 4f) else 1f

    /** The image for [scale] 1, 2 or 3 (the largest); [gif] picks the GIF version of animated emotes if there is one. */
    fun url(scale: Int = 2, gif: Boolean = false): String {
        val list = if (gif && gifUrls.isNotEmpty()) gifUrls else urls
        return list[(scale - 1).coerceIn(0, list.lastIndex)]
    }
}

/** The emotes one provider has for a channel ([channel] = true) or for everyone. */
data class EmoteSet(val provider: EmoteProvider, val channel: Boolean, val emotes: List<Emote>)

/**
 * A third-party emote service. Implementations only fetch and parse; caching and precedence live in
 * [EmoteRepository] and [EmoteIndex].
 */
interface EmoteSource {
    val provider: EmoteProvider

    suspend fun global(): List<Emote>

    /** The channel's emotes; empty (not an error) when the channel has no account on this service. */
    suspend fun channel(twitchUserId: String): List<Emote>

    /**
     * [global] (when [twitchUserId] is null) or [channel], unless it is unchanged since the response [validators]
     * came with. Services that answer conditional requests (BTTV: Last-Modified, FFZ: ETag) override this; the
     * default always downloads (7TV's REST API sends no validators).
     */
    suspend fun fetchIfChanged(twitchUserId: String?, validators: Validators?): Fetched =
        Fetched.Fresh(if (twitchUserId == null) global() else channel(twitchUserId), Validators.None)
}

/** HTTP cache validators of an earlier response, sent back as If-None-Match / If-Modified-Since. */
@Serializable
data class Validators(val etag: String? = null, val lastModified: String? = null) {
    val isEmpty: Boolean get() = etag == null && lastModified == null

    companion object {
        val None = Validators()
    }
}

/** The result of [EmoteSource.fetchIfChanged]. */
sealed interface Fetched {
    data class Fresh(val emotes: List<Emote>, val validators: Validators) : Fetched
    data object NotModified : Fetched
}

/** A third-party emote API answered with an error status other than 404. */
class EmoteApiException(val provider: EmoteProvider, val status: Int) : IOException("${provider.label} emote API error $status")
