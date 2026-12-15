package app.ultraviolet.emotes

import app.ultraviolet.debug.DebugLog
import app.ultraviolet.twitch.catching
import app.ultraviolet.twitch.emotes.Emote
import app.ultraviolet.twitch.gql.EmoteCard
import app.ultraviolet.twitch.gql.EmoteCardGql
import app.ultraviolet.twitch.helix.User
import app.ultraviolet.twitch.orElse
import okhttp3.OkHttpClient
import java.util.Collections
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Twitch's emote card for any Twitch emote ([EmoteCardGql]: owner, type, tier), for the info sheet when the emote
 * isn't among the user's, the room's or the global ones (e.g. another channel's subscriber emote, used by a
 * subscriber, or anything at all for guests). Kept in memory for the app's run, also "Twitch doesn't know it";
 * a failed lookup is tried again the next time.
 */
@Singleton
class EmoteCards(private val gql: EmoteCardGql) {
    @Inject constructor(http: OkHttpClient) : this(EmoteCardGql(http))

    private val cache: MutableMap<String, EmoteCard?> = Collections.synchronizedMap(
        object : LinkedHashMap<String, EmoteCard?>(64, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, EmoteCard?>?) = size > MAX
        },
    )

    /** The card of Twitch emote [emoteId]; null when Twitch doesn't know it or couldn't be asked. */
    suspend fun card(emoteId: String): EmoteCard? {
        if (emoteId.isBlank()) return null
        synchronized(cache) { if (cache.containsKey(emoteId)) return cache[emoteId] }
        return catching {
            gql.card(emoteId).also { cache[emoteId] = it }
        }.orElse { e ->
            DebugLog.warn("emotes", "Emote card lookup failed (${e.javaClass.simpleName})")
            null
        }
    }

    companion object {
        private const val MAX = 500

        /** [tapped] with what the card says (owner, type, tier); the image URLs stay the tapped ones. */
        fun apply(tapped: Emote, card: EmoteCard): Emote = tapped.copy(
            ownerId = card.owner?.id ?: tapped.ownerId,
            type = card.type.ifEmpty { tapped.type },
            tier = card.tier.ifEmpty { tapped.tier },
            animated = tapped.animated || card.animated == true,
        )

        fun owner(card: EmoteCard): User? = card.owner?.let { User(it.id, it.login, it.displayName, it.profileImageUrl) }
    }
}
