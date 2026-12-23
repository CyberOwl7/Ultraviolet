package app.ultraviolet.twitch.emotes

import app.ultraviolet.twitch.helix.HelixClient
import app.ultraviolet.twitch.helix.HelixPage
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * Every Twitch emote [userId] may use, for the emote picker and autocomplete (`GET /chat/emotes/user`, scope
 * `user:read:emotes`): Twitch's globals and smilies, subscriptions, Bits tier and reward emotes, Hype Train,
 * limited-time, Prime/Turbo and channel-point emotes, of every type Twitch returns – nothing is filtered here.
 *
 * Follower emotes are only usable in their own channel, and Twitch only promises to include them for the channel
 * named in [broadcasterId] (pass the channel being watched): that's how a followed channel's follower emotes get
 * into the picker. Follows every page (Twitch doesn't say how many emotes a page holds) up to [maxPages]; the
 * broadcaster's own emotes come first, then the rest in Twitch's order, each emote once.
 *
 * Extensions in this file (not in HelixClient.kt) so the emote work stays out of the shared client file.
 */
suspend fun HelixClient.getUserEmotes(userId: String, broadcasterId: String? = null, maxPages: Int = 100): List<Emote> {
    val emotes = ArrayList<Emote>()
    var cursor: String? = null
    var pages = 0
    do {
        val page = get<EmotesPage>("chat/emotes/user") {
            addQueryParameter("user_id", userId)
            broadcasterId?.let { addQueryParameter("broadcaster_id", it) }
            cursor?.let { addQueryParameter("after", it) }
        }
        emotes += page.emotes { ownerOrNull(it.ownerId) }
        cursor = page.pagination?.cursor?.takeIf { it.isNotEmpty() && page.data.isNotEmpty() }
    } while (cursor != null && ++pages < maxPages)
    val (own, other) = emotes.partition { broadcasterId != null && it.ownerId == broadcasterId }
    return (own + other).distinctBy { it.id }
}

/**
 * The channel's own Twitch emotes (`GET /chat/emotes?broadcaster_id=`): subscriber emotes of every tier, Bits tier
 * emotes and follower emotes, whether or not the user may use them. For the emote info sheet ("Tier 2 sub emote of
 * …") and to download the channel's emote images ahead of time.
 */
suspend fun HelixClient.getChannelEmotes(broadcasterId: String): List<Emote> =
    get<EmotesPage>("chat/emotes") { addQueryParameter("broadcaster_id", broadcasterId) }.emotes { broadcasterId }

/** Twitch's global emotes (`GET /chat/emotes/global`). */
suspend fun HelixClient.getGlobalEmotes(): List<Emote> =
    get<EmotesPage>("chat/emotes/global").emotes { null }.map { if (it.type.isEmpty()) it.copy(type = "globals") else it }

/** Twitch's own CDN URL for emote [id]; "default" is the animated version where there is one, as chat uses it. */
fun twitchEmoteUrl(id: String, animated: Boolean, scale: Int = 2, dark: Boolean = true): String =
    TEMPLATE.fill(id, if (animated) "default" else "static", if (dark) "dark" else "light", "${scale.coerceIn(1, 3)}.0")

/** Owner IDs Twitch uses for emotes that belong to no channel (globals, smilies, Prime, Turbo, ...). */
private fun ownerOrNull(ownerId: String): String? = ownerId.takeUnless { it.isEmpty() || it == "0" || it == "twitch" }

private fun String.fill(id: String, format: String, theme: String, scale: String) =
    replace("{{id}}", id).replace("{{format}}", format).replace("{{theme_mode}}", theme).replace("{{scale}}", scale)

/** The page's emotes; [owner] says which channel each belongs to (null: none). */
private inline fun EmotesPage.emotes(owner: (HelixEmote) -> String?): List<Emote> {
    val template = template.ifEmpty { TEMPLATE }
    return data.map { e ->
        // Same URLs as chat uses for Twitch emotes (Fragment.Emote.url), so the image cache is shared: "default" is
        // the animated GIF where there is one. Twitch's GIFs animate on every Android version.
        val animated = "animated" in e.format
        val urls = listOf("1.0", "2.0", "3.0").map { template.fill(e.id, if (animated) "default" else "static", "dark", it) }
        Emote(
            e.name, e.id, EmoteProvider.Twitch, animated = animated, zeroWidth = false, width = 28, height = 28, urls = urls,
            ownerId = owner(e), type = e.emoteType, tier = e.tier,
        )
    }
}

private const val TEMPLATE = "https://static-cdn.jtvnw.net/emoticons/v2/{{id}}/{{format}}/{{theme_mode}}/{{scale}}"

@Serializable
internal data class EmotesPage(
    val data: List<HelixEmote> = emptyList(),
    val template: String = "",
    val pagination: HelixPage.Pagination? = null,
)

/** [ownerId] comes with a user's emotes, [tier] with a channel's. */
@Serializable
internal data class HelixEmote(
    val id: String,
    val name: String,
    val format: List<String> = emptyList(),
    val tier: String = "",
    @SerialName("owner_id") val ownerId: String = "",
    @SerialName("emote_type") val emoteType: String = "",
)
