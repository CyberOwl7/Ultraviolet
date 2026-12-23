package app.ultraviolet.twitch.emotes

import app.ultraviolet.twitch.TwitchJson
import app.ultraviolet.twitch.parsing
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import okhttp3.OkHttpClient
import java.util.concurrent.ConcurrentHashMap

/**
 * 7TV through its v3 REST API: the global emote set, and a channel's active set via its Twitch user ID.
 *
 * An emote in a set is an "active emote" (its name in that set, which can be an alias, plus flags) wrapping the
 * emote itself (`data`: animated, host files with sizes). Zero-width is flagged on either level: bit 0 of the
 * active emote's flags or bit 8 of the emote's own flags (7TV's ZERO_WIDTH), so both are honored.
 */
class SevenTvEmotes(
    private val http: OkHttpClient,
    private val baseUrl: String = "https://7tv.io/v3",
) : EmoteSource {
    override val provider = EmoteProvider.SevenTv

    /** Twitch channel ID -> its 7TV active set and 7TV user, remembered from the last [channel] download. */
    private val refs = ConcurrentHashMap<String, SevenTvChannelRef>()

    /** [twitchUserId]'s active 7TV emote set (for live updates over the EventAPI); downloads the channel if unknown. */
    suspend fun channelRef(twitchUserId: String): SevenTvChannelRef? = refs[twitchUserId] ?: run {
        channel(twitchUserId)
        refs[twitchUserId]
    }

    /** [twitchUserId]'s channel uses the set [setId] now (told live). */
    fun switched(twitchUserId: String, setId: String) {
        refs.computeIfPresent(twitchUserId) { _, ref -> ref.copy(emoteSetId = setId) }
    }

    override suspend fun global(): List<Emote> = emoteSet("global")

    /** One emote set by its 7TV ID (e.g. a channel's new active set after a switch). */
    suspend fun emoteSet(setId: String): List<Emote> {
        val body = http.getOrNull("$baseUrl/emote-sets/$setId", provider) ?: return emptyList()
        return parsing { TwitchJson.decodeFromString<StvEmoteSet>(body).toEmotes() }
    }

    override suspend fun channel(twitchUserId: String): List<Emote> {
        val body = http.getOrNull("$baseUrl/users/twitch/$twitchUserId", provider) ?: return emptyList()
        val (user, emotes) = parsing { TwitchJson.decodeFromString<StvUser>(body).let { it to it.emoteSet?.toEmotes().orEmpty() } }
        val setId = user.emoteSet?.id ?: user.emoteSetId
        if (setId != null) refs[twitchUserId] = SevenTvChannelRef(setId, user.user?.id)
        return emotes
    }

    @Serializable
    private data class StvUser(
        @SerialName("emote_set") val emoteSet: StvEmoteSet? = null,
        @SerialName("emote_set_id") val emoteSetId: String? = null,
        val user: StvAccount? = null,
    )

    @Serializable
    private data class StvAccount(val id: String? = null)

    @Serializable
    private data class StvEmoteSet(val id: String? = null, val emotes: List<StvActiveEmote>? = null)

    @Serializable
    private data class StvActiveEmote(val id: String, val name: String, val flags: Int = 0, val data: StvEmoteData? = null)

    @Serializable
    private data class StvEmoteData(
        val animated: Boolean = false,
        val flags: Int = 0,
        val host: StvHost? = null,
        /** The 7TV user who uploaded it. */
        val owner: StvOwner? = null,
    )

    @Serializable
    private data class StvOwner(@SerialName("display_name") val displayName: String = "")

    @Serializable
    private data class StvHost(val url: String, val files: List<StvFile> = emptyList())

    @Serializable
    private data class StvFile(val name: String, val width: Int = 0, val height: Int = 0)

    companion object {
        private val SCALES = listOf("1x", "2x", "3x")
        private const val ACTIVE_ZERO_WIDTH = 1
        private const val EMOTE_ZERO_WIDTH = 1 shl 8

        /** One "active emote" (an emote in a set) as the REST API and the EventAPI's `emote_set.update` send it. */
        fun activeEmote(json: JsonElement): Emote? =
            runCatching { TwitchJson.decodeFromJsonElement(StvActiveEmote.serializer(), json).toEmote() }.getOrNull()

        private fun StvEmoteSet.toEmotes(): List<Emote> = emotes.orEmpty().mapNotNull { it.toEmote() }

        private fun StvActiveEmote.toEmote(): Emote? {
            val data = data ?: return null
            val host = data.host ?: return null
            val base = absolute(host.url)
            val files = host.files.associateBy { it.name }
            val webp = SCALES.map { "$it.webp" }
            if (webp.none { it in files }) return null
            val first = files["1x.webp"]
            return Emote(
                name = name,
                id = id,
                provider = EmoteProvider.SevenTv,
                animated = data.animated,
                zeroWidth = (flags and ACTIVE_ZERO_WIDTH) != 0 || (data.flags and EMOTE_ZERO_WIDTH) != 0,
                width = first?.width ?: 0,
                height = first?.height ?: 0,
                urls = webp.map { "$base/$it" },
                gifUrls = if (data.animated) SCALES.map { "$base/$it.gif" } else emptyList(),
                creator = data.owner?.displayName?.ifBlank { null },
            )
        }
    }
}

/** A channel's 7TV account: its active emote set and (for set switches) its 7TV user ID. */
data class SevenTvChannelRef(val emoteSetId: String, val userId: String?)
