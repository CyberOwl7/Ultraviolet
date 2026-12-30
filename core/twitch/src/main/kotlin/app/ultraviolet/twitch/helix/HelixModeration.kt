package app.ultraviolet.twitch.helix

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

// Moderation endpoints of the Helix API (https://dev.twitch.tv/docs/api/reference), as extension functions so the
// mod toolkit doesn't have to edit HelixClient. In every call [moderatorId] must be the logged-in user (Twitch
// checks it against the token); for the broadcaster's own channel it is their own ID.

// ---- Bans, timeouts, warnings --------------------------------------------------------------------------------

/**
 * Bans [userId] (no [durationSeconds]) or times them out for 1..1,209,600 seconds. Also changes an existing
 * timeout's length. `POST /moderation/bans`.
 */
suspend fun HelixClient.banUser(
    broadcasterId: String,
    moderatorId: String,
    userId: String,
    durationSeconds: Int? = null,
    reason: String? = null,
): BanResult {
    val body = buildJsonObject {
        putJsonObject("data") {
            put("user_id", userId)
            durationSeconds?.let { put("duration", it) }
            reason?.takeIf { it.isNotBlank() }?.let { put("reason", it.take(MAX_REASON)) }
        }
    }
    return send<HelixData<BanResult>>("POST", "moderation/bans", body.toBody()) { ids(broadcasterId, moderatorId) }.data.first()
}

/** Ends a ban or a timeout. `DELETE /moderation/bans`. */
suspend fun HelixClient.unbanUser(broadcasterId: String, moderatorId: String, userId: String) {
    sendRaw("DELETE", "moderation/bans", null) {
        ids(broadcasterId, moderatorId)
        addQueryParameter("user_id", userId)
    }
}

/** Deletes one message (sent in the last 6 hours, by Twitch's documentation not by a mod or the broadcaster), or all of chat when [messageId] is null. */
suspend fun HelixClient.deleteChatMessages(broadcasterId: String, moderatorId: String, messageId: String?) {
    sendRaw("DELETE", "moderation/chat", null) {
        ids(broadcasterId, moderatorId)
        messageId?.let { addQueryParameter("message_id", it) }
    }
}

/** Warns [userId]: they can't chat until they acknowledge it. [reason] is required by Twitch. `POST /moderation/warnings`. */
suspend fun HelixClient.warnUser(broadcasterId: String, moderatorId: String, userId: String, reason: String): Warning {
    val body = buildJsonObject {
        putJsonObject("data") {
            put("user_id", userId)
            put("reason", reason.take(MAX_REASON))
        }
    }
    return send<HelixData<Warning>>("POST", "moderation/warnings", body.toBody()) { ids(broadcasterId, moderatorId) }.data.first()
}

// ---- Suspicious users ------------------------------------------------------------------------------------------

/** How moderators can have Twitch treat a user they find suspicious. [event]: its name in EventSub's `low_trust_status`. */
enum class Suspicion(val api: String, val event: String) {
    /** Their messages are pointed out to the moderators. */
    Monitored("ACTIVE_MONITORING", "active_monitoring"),
    /** Only moderators see their messages. */
    Restricted("RESTRICTED", "restricted"),
    ;

    companion object {
        fun ofEvent(lowTrustStatus: String): Suspicion? = entries.firstOrNull { it.event == lowTrustStatus }
    }
}

/**
 * Marks [userId] as suspicious, or takes the mark off ([suspicion] null). `POST` or `DELETE /moderation/suspicious_users`,
 * scope `moderator:manage:suspicious_users`. Twitch has no way to ask how a user is marked now.
 */
suspend fun HelixClient.setSuspicion(broadcasterId: String, moderatorId: String, userId: String, suspicion: Suspicion?) {
    if (suspicion == null) {
        sendRaw("DELETE", "moderation/suspicious_users", null) {
            ids(broadcasterId, moderatorId)
            addQueryParameter("user_id", userId)
        }
        return
    }
    val body = buildJsonObject {
        put("user_id", userId)
        put("status", suspicion.api)
    }
    sendRaw("POST", "moderation/suspicious_users", body.toBody()) { ids(broadcasterId, moderatorId) }
}

// ---- AutoMod and unban requests ------------------------------------------------------------------------------

/** Approves ([allow]) or denies a message AutoMod held for review. `POST /moderation/automod/message`. */
suspend fun HelixClient.manageHeldAutoModMessage(moderatorId: String, messageId: String, allow: Boolean) {
    val body = buildJsonObject {
        put("user_id", moderatorId)
        put("msg_id", messageId)
        put("action", if (allow) "ALLOW" else "DENY")
    }
    sendRaw("POST", "moderation/automod/message", body.toBody()) {}
}

/** Unban requests with [status] (pending, approved, denied, acknowledged, canceled). `GET /moderation/unban_requests`. */
suspend fun HelixClient.getUnbanRequests(
    broadcasterId: String,
    moderatorId: String,
    status: String = "pending",
    after: String? = null,
): HelixPage<UnbanRequest> = get("moderation/unban_requests") {
    ids(broadcasterId, moderatorId)
    addQueryParameter("status", status)
    page(after)
}

/**
 * Approves or denies an unban request, with an optional note to the user. `PATCH /moderation/unban_requests`.
 */
suspend fun HelixClient.resolveUnbanRequest(
    broadcasterId: String,
    moderatorId: String,
    requestId: String,
    approve: Boolean,
    resolutionText: String? = null,
): UnbanRequest {
    return send<HelixData<UnbanRequest>>("PATCH", "moderation/unban_requests", EMPTY_REQUEST) {
        ids(broadcasterId, moderatorId)
        addQueryParameter("unban_request_id", requestId)
        addQueryParameter("status", if (approve) "approved" else "denied")
        resolutionText?.takeIf { it.isNotBlank() }?.let { addQueryParameter("resolution_text", it.take(MAX_REASON)) }
    }.data.first()
}

// ---- Chat settings, shield mode, announcements ---------------------------------------------------------------

/** The chat modes. With [moderatorId] the response also has the chat delay. `GET /chat/settings`. */
suspend fun HelixClient.getChatSettings(broadcasterId: String, moderatorId: String? = null): ChatSettings =
    get<HelixData<ChatSettings>>("chat/settings") {
        addQueryParameter("broadcaster_id", broadcasterId)
        moderatorId?.let { addQueryParameter("moderator_id", it) }
    }.data.first()

/** Changes only the modes set in [update]. `PATCH /chat/settings`. */
suspend fun HelixClient.updateChatSettings(
    broadcasterId: String,
    moderatorId: String,
    update: ChatSettingsUpdate,
): ChatSettings {
    val body = buildJsonObject {
        update.emoteMode?.let { put("emote_mode", it) }
        update.followerMode?.let { on ->
            put("follower_mode", on)
            if (on) update.followerModeMinutes?.let { put("follower_mode_duration", it) }
        }
        update.slowMode?.let { on ->
            put("slow_mode", on)
            if (on) update.slowModeSeconds?.let { put("slow_mode_wait_time", it) }
        }
        update.subscriberMode?.let { put("subscriber_mode", it) }
        update.uniqueChatMode?.let { put("unique_chat_mode", it) }
    }
    return send<HelixData<ChatSettings>>("PATCH", "chat/settings", body.toBody()) { ids(broadcasterId, moderatorId) }.data.first()
}

/** `GET /moderation/shield_mode`. */
suspend fun HelixClient.getShieldMode(broadcasterId: String, moderatorId: String): ShieldModeStatus =
    get<HelixData<ShieldModeStatus>>("moderation/shield_mode") { ids(broadcasterId, moderatorId) }.data.first()

/** Turns shield mode on or off. `PUT /moderation/shield_mode`. */
suspend fun HelixClient.setShieldMode(broadcasterId: String, moderatorId: String, active: Boolean): ShieldModeStatus {
    val body = buildJsonObject { put("is_active", active) }
    return send<HelixData<ShieldModeStatus>>("PUT", "moderation/shield_mode", body.toBody()) { ids(broadcasterId, moderatorId) }.data.first()
}

/** [color]: blue, green, orange, purple or primary. Twitch allows one announcement every 2 seconds per channel. */
suspend fun HelixClient.sendAnnouncement(broadcasterId: String, moderatorId: String, message: String, color: String? = null) {
    val body = buildJsonObject {
        put("message", message.take(500))
        color?.let { put("color", it) }
    }
    sendRaw("POST", "chat/announcements", body.toBody().once()) { ids(broadcasterId, moderatorId) }
}

// ---- People --------------------------------------------------------------------------------------------------

/**
 * Whether [userId] follows [broadcasterId], and since when; null when they don't. Only works for the broadcaster
 * and their moderators (otherwise Twitch returns an empty list, which also reads as "not following").
 * `GET /channels/followers?user_id=`.
 */
suspend fun HelixClient.getFollow(broadcasterId: String, userId: String): ChannelFollower? =
    get<HelixPage<ChannelFollower>>("channels/followers") {
        addQueryParameter("broadcaster_id", broadcasterId)
        addQueryParameter("user_id", userId)
    }.data.firstOrNull()

/** Every channel [userId] moderates. `GET /moderation/channels`. */
suspend fun HelixClient.getAllModeratedChannels(userId: String): List<ModeratedChannel> = allPages(2000) { cursor ->
    get("moderation/channels") {
        addQueryParameter("user_id", userId)
        page(cursor)
    }
}

private const val MAX_REASON = 500

// ---- Models --------------------------------------------------------------------------------------------------

@Serializable
data class BanResult(
    @SerialName("broadcaster_id") val broadcasterId: String = "",
    @SerialName("moderator_id") val moderatorId: String = "",
    @SerialName("user_id") val userId: String = "",
    @SerialName("created_at") val createdAt: String = "",
    /** Null for a ban, the end of the timeout otherwise. */
    @SerialName("end_time") val endTime: String? = null,
)

@Serializable
data class Warning(
    @SerialName("broadcaster_id") val broadcasterId: String = "",
    @SerialName("user_id") val userId: String = "",
    @SerialName("moderator_id") val moderatorId: String = "",
    val reason: String = "",
)

@Serializable
data class UnbanRequest(
    val id: String,
    @SerialName("broadcaster_id") val broadcasterId: String = "",
    @SerialName("broadcaster_login") val broadcasterLogin: String = "",
    @SerialName("moderator_id") val moderatorId: String? = null,
    @SerialName("moderator_login") val moderatorLogin: String? = null,
    @SerialName("user_id") val userId: String,
    @SerialName("user_login") val userLogin: String = "",
    @SerialName("user_name") val userName: String = "",
    val text: String = "",
    /** pending, approved, denied, acknowledged or canceled. */
    val status: String = "",
    @SerialName("created_at") val createdAt: String = "",
    @SerialName("resolved_at") val resolvedAt: String? = null,
    @SerialName("resolution_text") val resolutionText: String? = null,
)

@Serializable
data class ChatSettings(
    @SerialName("broadcaster_id") val broadcasterId: String = "",
    @SerialName("emote_mode") val emoteMode: Boolean = false,
    @SerialName("follower_mode") val followerMode: Boolean = false,
    @SerialName("follower_mode_duration") val followerModeMinutes: Int? = null,
    @SerialName("slow_mode") val slowMode: Boolean = false,
    @SerialName("slow_mode_wait_time") val slowModeSeconds: Int? = null,
    @SerialName("subscriber_mode") val subscriberMode: Boolean = false,
    @SerialName("unique_chat_mode") val uniqueChatMode: Boolean = false,
    @SerialName("non_moderator_chat_delay") val chatDelay: Boolean = false,
    @SerialName("non_moderator_chat_delay_duration") val chatDelaySeconds: Int? = null,
)

/** A partial chat settings change: null fields stay as they are. Durations only count when their mode is on. */
data class ChatSettingsUpdate(
    val emoteMode: Boolean? = null,
    val followerMode: Boolean? = null,
    /** 0..129600 (three months). */
    val followerModeMinutes: Int? = null,
    val slowMode: Boolean? = null,
    /** 3..120. */
    val slowModeSeconds: Int? = null,
    val subscriberMode: Boolean? = null,
    val uniqueChatMode: Boolean? = null,
)

@Serializable
data class ShieldModeStatus(
    @SerialName("is_active") val isActive: Boolean = false,
    @SerialName("moderator_id") val moderatorId: String = "",
    @SerialName("moderator_login") val moderatorLogin: String = "",
    @SerialName("moderator_name") val moderatorName: String = "",
    @SerialName("last_activated_at") val lastActivatedAt: String = "",
)

@Serializable
data class ChannelFollower(
    @SerialName("user_id") val userId: String,
    @SerialName("user_login") val userLogin: String = "",
    @SerialName("user_name") val userName: String = "",
    @SerialName("followed_at") val followedAt: String = "",
)

