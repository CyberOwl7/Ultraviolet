package app.ultraviolet.twitch.gql

import app.ultraviolet.twitch.playback.PlaybackResolver
import app.ultraviolet.twitch.gqlData
import app.ultraviolet.twitch.postGql
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import okhttp3.OkHttpClient

/** What Twitch's emote card says about one Twitch emote. */
data class EmoteCard(
    val id: String,
    val name: String,
    /** In Helix's spelling (`subscriptions`, `follower`, `globals`, `bitstier`, …), so the app has one vocabulary. */
    val type: String,
    /** "1000" / "2000" / "3000" for subscriber emotes (Helix's spelling), else "". */
    val tier: String,
    val animated: Boolean?,
    /** The owning channel; null for global emotes (Twitch gives an owner without a name for those). */
    val owner: Owner?,
    /** Bits needed to unlock a bits-tier emote. */
    val bitsThreshold: Int? = null,
) {
    data class Owner(val id: String, val login: String, val displayName: String, val profileImageUrl: String)
}

/**
 * Any Twitch emote by its ID, the way Twitch's website fills the card that opens when an emote is clicked in chat
 * (`emote(id:)` of its GraphQL API: name, type, subscription tier, owner). Helix has no such lookup; it only lists
 * the user's own, a channel's and the global emotes.
 *
 * Anonymous (no login sent), read-only, unofficial and isolated here. Checked against gql.twitch.tv on 2026-11-26
 * without a login: `xqcOmega` → `type: SUBSCRIPTIONS`, `subscriptionTier: TIER_1`, owner `xqc`; `Kappa` →
 * `GLOBALS`, owner `null` (with a "Cannot return null for non-nullable field User.login" note); an unknown ID →
 * `emote: null`.
 */
class EmoteCardGql(
    private val http: OkHttpClient,
    private val gqlUrl: String = "https://gql.twitch.tv/gql",
    private val clientId: String = PlaybackResolver.WEB_PLAYER_CLIENT_ID,
) {
    /** The card of [emoteId], or null when Twitch doesn't know the emote. Throws when Twitch can't be asked. */
    suspend fun card(emoteId: String): EmoteCard? {
        val body = buildJsonObject {
            put("operationName", "EmoteCard")
            put("query", QUERY)
            putJsonObject("variables") { put("emoteID", emoteId) }
        }
        val text = http.postGql(gqlUrl, clientId, body)
        return parse(text)
    }

    companion object {
        val QUERY = """
            query EmoteCard(${'$'}emoteID: ID!) {
              emote(id: ${'$'}emoteID) {
                id token type assetType subscriptionTier
                bitsBadgeTierSummary { threshold }
                owner { id login displayName profileImageURL(width: 70) }
              }
            }
        """.trimIndent()

        /** Reads the answer; null when the emote doesn't exist. Throws on an answer without data. */
        fun parse(text: String): EmoteCard? {
            val data = gqlData(text)
            val emote = data["emote"] as? JsonObject ?: return null
            val id = emote.str("id") ?: return null
            val owner = (emote["owner"] as? JsonObject)?.let { o ->
                val ownerId = o.str("id")
                val login = o.str("login")
                if (ownerId.isNullOrBlank() || login.isNullOrBlank() || ownerId == "0") null
                else EmoteCard.Owner(ownerId, login, o.str("displayName") ?: login, o.str("profileImageURL").orEmpty())
            }
            return EmoteCard(
                id = id,
                name = emote.str("token").orEmpty(),
                type = helixType(emote.str("type")),
                tier = helixTier(emote.str("subscriptionTier")),
                animated = emote.str("assetType")?.let { it.equals("ANIMATED", ignoreCase = true) },
                owner = owner,
                bitsThreshold = ((emote["bitsBadgeTierSummary"] as? JsonObject)?.get("threshold") as? JsonPrimitive)?.intOrNull,
            )
        }

        /**
         * GraphQL's `EmoteType` in Helix's spelling. Seen live: `SUBSCRIPTIONS`, `GLOBALS`. The others follow
         * Twitch's naming; anything unknown becomes lower case without underscores (the info sheet then shows no kind).
         */
        fun helixType(gql: String?): String = when (val t = gql?.uppercase().orEmpty()) {
            "" -> ""
            "BITS_BADGE_TIERS" -> "bitstier"
            else -> t.lowercase().replace("_", "")
        }

        /** `TIER_1` → "1000" (Helix's spelling); "" when not a subscriber emote. */
        fun helixTier(gql: String?): String = gql?.substringAfter("TIER_", "")?.toIntOrNull()?.let { "${it}000" }.orEmpty()

        private fun JsonObject.str(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull
    }
}
