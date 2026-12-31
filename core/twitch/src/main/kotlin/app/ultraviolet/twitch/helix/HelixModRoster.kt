package app.ultraviolet.twitch.helix

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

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
        page(after)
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

/** The channel's blocked terms (every page, up to [max]). `GET /moderation/blocked_terms`. */
suspend fun HelixClient.getAllBlockedTerms(broadcasterId: String, moderatorId: String, max: Int = 1_000): List<BlockedTerm> =
    allPages(max, BlockedTerm::id) { cursor ->
        get("moderation/blocked_terms") {
            ids(broadcasterId, moderatorId)
            page(cursor)
        }
    }

/** Adds [text] (2..500 characters; `*` only at its start or end). `POST /moderation/blocked_terms`. */
suspend fun HelixClient.addBlockedTerm(broadcasterId: String, moderatorId: String, text: String): BlockedTerm {
    val body = buildJsonObject { put("text", text.take(500)) }
    return send<HelixData<BlockedTerm>>("POST", "moderation/blocked_terms", body.toBody()) { ids(broadcasterId, moderatorId) }.data.first()
}

/** `DELETE /moderation/blocked_terms`. */
suspend fun HelixClient.removeBlockedTerm(broadcasterId: String, moderatorId: String, id: String) {
    sendRaw("DELETE", "moderation/blocked_terms", null) {
        ids(broadcasterId, moderatorId)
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
suspend fun HelixClient.setVip(broadcasterId: String, userId: String, add: Boolean) = setMember("channels/vips", broadcasterId, userId, add)

/** `POST /moderation/moderators` (or `DELETE` with [add] false). */
suspend fun HelixClient.setModerator(broadcasterId: String, userId: String, add: Boolean) =
    setMember("moderation/moderators", broadcasterId, userId, add)

private suspend fun HelixClient.setMember(path: String, broadcasterId: String, userId: String, add: Boolean) {
    sendRaw(if (add) "POST" else "DELETE", path, if (add) EMPTY_JSON else null) {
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

/** The broadcaster's VIPs (every page, up to [max]). `GET /channels/vips` (channel:read:vips or channel:manage:vips). */
suspend fun HelixClient.getAllVips(broadcasterId: String, max: Int = 1_000): List<ChannelMember> =
    members("channels/vips", broadcasterId, max)

/**
 * The broadcaster's moderators (every page, up to [max]). `GET /moderation/moderators` (moderation:read or
 * channel:manage:moderators).
 */
suspend fun HelixClient.getAllModerators(broadcasterId: String, max: Int = 1_000): List<ChannelMember> =
    members("moderation/moderators", broadcasterId, max)

private suspend fun HelixClient.members(path: String, broadcasterId: String, max: Int): List<ChannelMember> = allPages(max, ChannelMember::userId) { cursor ->
    get(path) {
        addQueryParameter("broadcaster_id", broadcasterId)
        page(cursor)
    }
}
