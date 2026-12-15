package app.ultraviolet.twitch.helix

import app.ultraviolet.twitch.TwitchJson
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody

// Banned users, blocked terms, VIPs and moderators (https://dev.twitch.tv/docs/api/reference/moderation, checked
// 2026-12-13). Banned users and adding VIPs/moderators are the broadcaster's own channel only; blocked terms work
// for moderators too ([moderatorId] = the logged-in user).

// ---- Banned users --------------------------------------------------------------------------------------------

/**
 * One page (up to 100) of the users banned or timed out in the broadcaster's own channel, or only [userIds] (≤ 100)
 * among them. `GET /moderation/banned` (broadcaster_id must be the logged-in user).
 */
suspend fun HelixClient.getBannedUsers(broadcasterId: String, userIds: List<String> = emptyList(), after: String? = null): HelixPage<BannedUser> =
    get("moderation/banned") {
        addQueryParameter("broadcaster_id", broadcasterId)
        userIds.take(100).forEach { addQueryParameter("user_id", it) }
        addQueryParameter("first", "100")
        after?.let { addQueryParameter("after", it) }
    }

@Serializable
data class BannedUser(
    @SerialName("user_id") val userId: String = "",
    @SerialName("user_login") val userLogin: String = "",
    @SerialName("user_name") val userName: String = "",
    /** Empty for a ban, the end of the timeout (RFC 3339) otherwise. */
    @SerialName("expires_at") val expiresAt: String = "",
    @SerialName("created_at") val createdAt: String = "",
    val reason: String = "",
    @SerialName("moderator_login") val moderatorLogin: String = "",
    @SerialName("moderator_name") val moderatorName: String = "",
) {
    val isTimeout: Boolean get() = expiresAt.isNotBlank()
}

// ---- Blocked terms -------------------------------------------------------------------------------------------

/** One page (up to 100) of the channel's blocked terms. `GET /moderation/blocked_terms`. */
suspend fun HelixClient.getBlockedTerms(broadcasterId: String, moderatorId: String, after: String? = null): HelixPage<BlockedTerm> =
    get("moderation/blocked_terms") {
        addQueryParameter("broadcaster_id", broadcasterId)
        addQueryParameter("moderator_id", moderatorId)
        addQueryParameter("first", "100")
        after?.let { addQueryParameter("after", it) }
    }

/** Every blocked term (all pages, up to [max]). */
suspend fun HelixClient.getAllBlockedTerms(broadcasterId: String, moderatorId: String, max: Int = 1_000): List<BlockedTerm> =
    allPages(max) { getBlockedTerms(broadcasterId, moderatorId, it) }

/** Adds [text] (2..500 characters; `*` only at its start or end). `POST /moderation/blocked_terms`. */
suspend fun HelixClient.addBlockedTerm(broadcasterId: String, moderatorId: String, text: String): BlockedTerm {
    val body = buildJsonObject { put("text", text.take(500)) }.toString().toRequestBody(JSON_TYPE)
    val answer = sendRaw("POST", "moderation/blocked_terms", body) {
        addQueryParameter("broadcaster_id", broadcasterId)
        addQueryParameter("moderator_id", moderatorId)
    }
    return TwitchJson.decodeFromString<HelixData<BlockedTerm>>(answer).data.first()
}

/** `DELETE /moderation/blocked_terms`. */
suspend fun HelixClient.removeBlockedTerm(broadcasterId: String, moderatorId: String, id: String) {
    sendRaw("DELETE", "moderation/blocked_terms", null) {
        addQueryParameter("broadcaster_id", broadcasterId)
        addQueryParameter("moderator_id", moderatorId)
        addQueryParameter("id", id)
    }
}

@Serializable
data class BlockedTerm(
    val id: String = "",
    val text: String = "",
    @SerialName("created_at") val createdAt: String = "",
    /** Empty for a permanent term (AutoMod adds terms that expire). */
    @SerialName("expires_at") val expiresAt: String? = null,
)

// ---- VIPs and moderators (own channel; needs channel:manage:vips / channel:manage:moderators) -----------------

/** `POST /channels/vips` (or `DELETE` with [add] false). */
suspend fun HelixClient.setVip(broadcasterId: String, userId: String, add: Boolean) {
    sendRaw(if (add) "POST" else "DELETE", "channels/vips", if (add) EMPTY_JSON.toRequestBody(JSON_TYPE) else null) {
        addQueryParameter("broadcaster_id", broadcasterId)
        addQueryParameter("user_id", userId)
    }
}

/** `POST /moderation/moderators` (or `DELETE` with [add] false). */
suspend fun HelixClient.setModerator(broadcasterId: String, userId: String, add: Boolean) {
    sendRaw(if (add) "POST" else "DELETE", "moderation/moderators", if (add) EMPTY_JSON.toRequestBody(JSON_TYPE) else null) {
        addQueryParameter("broadcaster_id", broadcasterId)
        addQueryParameter("user_id", userId)
    }
}

/** One VIP or moderator of a channel. */
@Serializable
data class ChannelMember(
    @SerialName("user_id") val userId: String = "",
    @SerialName("user_login") val userLogin: String = "",
    @SerialName("user_name") val userName: String = "",
)

/** One page (up to 100) of the broadcaster's VIPs. `GET /channels/vips` (channel:read:vips or channel:manage:vips). */
suspend fun HelixClient.getVips(broadcasterId: String, after: String? = null): HelixPage<ChannelMember> =
    get("channels/vips") {
        addQueryParameter("broadcaster_id", broadcasterId)
        addQueryParameter("first", "100")
        after?.let { addQueryParameter("after", it) }
    }

/**
 * One page (up to 100) of the broadcaster's moderators. `GET /moderation/moderators` (moderation:read or
 * channel:manage:moderators).
 */
suspend fun HelixClient.getModerators(broadcasterId: String, after: String? = null): HelixPage<ChannelMember> =
    get("moderation/moderators") {
        addQueryParameter("broadcaster_id", broadcasterId)
        addQueryParameter("first", "100")
        after?.let { addQueryParameter("after", it) }
    }

/** Every VIP (all pages, up to [max]). */
suspend fun HelixClient.getAllVips(broadcasterId: String, max: Int = 1_000): List<ChannelMember> =
    allPages(max) { getVips(broadcasterId, it) }

/** Every moderator (all pages, up to [max]). */
suspend fun HelixClient.getAllModerators(broadcasterId: String, max: Int = 1_000): List<ChannelMember> =
    allPages(max) { getModerators(broadcasterId, it) }

private const val EMPTY_JSON = "{}"
private val JSON_TYPE = "application/json".toMediaType()
