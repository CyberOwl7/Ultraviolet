package app.ultraviolet.twitch.helix

import app.ultraviolet.twitch.text.CoreText
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject

@Serializable
data class HelixPage<T>(val data: List<T> = emptyList(), val pagination: Pagination? = null) {
    @Serializable
    data class Pagination(val cursor: String? = null)

    /** The cursor of the next page; null when this was the last (no cursor, or an empty page). */
    val nextCursor: String? get() = pagination?.cursor?.takeIf { it.isNotEmpty() && data.isNotEmpty() }
}

/**
 * Every item of a paged Helix list, asking [page] for one page after another until the last or [max] items. Each
 * [key] once: the list goes on changing while it is read (streams change places as viewers come and go), so a page can
 * repeat items of the one before, and a list on screen with the same item twice crashes.
 */
internal suspend fun <T> allPages(max: Int, key: (T) -> String, page: suspend (cursor: String?) -> HelixPage<T>): List<T> {
    val out = LinkedHashMap<String, T>()
    var read = 0 // not out.size: pages that only repeat must come to an end too
    var cursor: String? = null
    do {
        val p = page(cursor)
        p.data.forEach { out.putIfAbsent(key(it), it) }
        read += p.data.size
        cursor = p.nextCursor
    } while (cursor != null && read < max)
    return out.values.toList()
}

@Serializable
data class HelixData<T>(val data: List<T> = emptyList())

@Serializable
data class User(
    val id: String,
    val login: String,
    @SerialName("display_name") val displayName: String,
    @SerialName("profile_image_url") val profileImageUrl: String = "",
    val description: String = "",
    @SerialName("broadcaster_type") val broadcasterType: String = "",
    @SerialName("created_at") val createdAt: String = "",
)

@Serializable
data class Stream(
    val id: String,
    @SerialName("user_id") val userId: String,
    @SerialName("user_login") val userLogin: String,
    @SerialName("user_name") val userName: String,
    @SerialName("game_id") val gameId: String = "",
    @SerialName("game_name") val gameName: String = "",
    val title: String = "",
    @SerialName("viewer_count") val viewerCount: Int = 0,
    @SerialName("started_at") val startedAt: String = "",
    val language: String = "",
    @SerialName("thumbnail_url") val thumbnailUrl: String = "",
    val tags: List<String> = emptyList(),
) {
    /** The preview image at a given size (Twitch's URL has {width}x{height} placeholders). */
    fun thumbnail(width: Int, height: Int): String =
        thumbnailUrl.replace("{width}", width.toString()).replace("{height}", height.toString())
}

@Serializable
data class ChannelSearchResult(
    val id: String,
    @SerialName("broadcaster_login") val login: String,
    @SerialName("display_name") val displayName: String,
    @SerialName("game_name") val gameName: String = "",
    @SerialName("is_live") val isLive: Boolean = false,
    @SerialName("thumbnail_url") val thumbnailUrl: String = "",
    val title: String = "",
    val tags: List<String> = emptyList(),
)

@Serializable
data class ModeratedChannel(
    @SerialName("broadcaster_id") val broadcasterId: String,
    @SerialName("broadcaster_login") val broadcasterLogin: String,
    @SerialName("broadcaster_name") val broadcasterName: String,
)

@Serializable
data class BadgeSet(@SerialName("set_id") val setId: String, val versions: List<BadgeVersion> = emptyList()) {
    @Serializable
    data class BadgeVersion(
        val id: String,
        @SerialName("image_url_2x") val imageUrl2x: String = "",
        @SerialName("image_url_4x") val imageUrl4x: String = "",
        val title: String = "",
        val description: String = "",
    )
}

@Serializable
data class SentChatMessage(
    @SerialName("message_id") val messageId: String = "",
    @SerialName("is_sent") val isSent: Boolean = false,
    @SerialName("drop_reason") val dropReason: DropReason? = null,
) {
    /** Why Twitch dropped it, for a "Not sent: …" line: its message, else its code. */
    val dropText: String get() = dropReason?.message?.ifBlank { null } ?: dropReason?.code?.ifBlank { null } ?: CoreText.UNKNOWN_REASON()

    @Serializable
    data class DropReason(val code: String = "", val message: String = "")
}

@Serializable
data class EventSubSubscription(
    val id: String,
    val status: String = "",
    val type: String,
    val version: String,
    val condition: JsonObject = JsonObject(emptyMap()),
    /** For a WebSocket subscription: method, session_id, connected_at (and disconnected_at). */
    val transport: JsonObject = JsonObject(emptyMap()),
)

/**
 * A cheer (Bits emote): "Cheer100" in chat is [prefix] at the tier for 100 Bits. Helix `bits/cheermotes`: Twitch's
 * global ones (Cheer, Uni, Kappa, ...; [type] "global_first_party"/"global_third_party") and, with a broadcaster,
 * the channel's own ("channel_custom").
 */
@Serializable
data class Cheermote(
    val prefix: String,
    val tiers: List<CheermoteTier> = emptyList(),
    val type: String = "",
) {
    val isGlobal: Boolean get() = type.startsWith("global")

    /** The tier [bits] reach: the highest whose minimum they meet (the lowest when below all). */
    fun tierFor(bits: Int): CheermoteTier? =
        tiers.filter { it.minBits <= bits }.maxByOrNull { it.minBits } ?: tiers.minByOrNull { it.minBits }
}

@Serializable
data class CheermoteTier(
    @SerialName("min_bits") val minBits: Int,
    val id: String = "",
    /** The tier's colour, "#RRGGBB" (Twitch shows the cheered amount in it). */
    val color: String = "",
    /** background ("dark"/"light") -> "animated"/"static" -> scale ("1", "1.5", "2", "3", "4") -> image URL. */
    val images: Map<String, Map<String, Map<String, String>>> = emptyMap(),
) {
    /** The image for the theme's background, animated (GIF) unless [animated] is off, at [scale] (or the nearest there is). */
    fun url(dark: Boolean, animated: Boolean = true, scale: Int = 2): String? {
        val background = images[if (dark) "dark" else "light"] ?: images.values.firstOrNull() ?: return null
        val format = background[if (animated) "animated" else "static"] ?: background.values.firstOrNull() ?: return null
        return format[scale.toString()] ?: format.entries.sortedBy { it.key.toFloatOrNull() ?: 0f }.lastOrNull { (it.key.toFloatOrNull() ?: 0f) <= scale }?.value
            ?: format.values.lastOrNull()
    }
}
