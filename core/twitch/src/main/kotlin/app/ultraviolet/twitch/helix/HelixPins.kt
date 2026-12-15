package app.ultraviolet.twitch.helix

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import okhttp3.HttpUrl
import okhttp3.RequestBody.Companion.toRequestBody

// Pinned chat messages (Helix "Pinned Chat", generally available since 2026-05-29). All need
// moderator:manage:chat_messages (reading also works with moderator:read:chat_messages); [moderatorId] is the
// logged-in user. There is no EventSub event for pins: the app asks now and then (see ChannelModViewModel).

/** A message a moderator or the broadcaster pinned to the top of chat. */
@Serializable
data class PinnedChatMessage(
    @SerialName("message_id") val messageId: String,
    @SerialName("broadcaster_id") val broadcasterId: String = "",
    @SerialName("sender_user_id") val senderUserId: String = "",
    @SerialName("sender_user_login") val senderLogin: String = "",
    @SerialName("sender_user_name") val senderName: String = "",
    @SerialName("pinned_by_user_id") val pinnedById: String = "",
    @SerialName("pinned_by_user_login") val pinnedByLogin: String = "",
    @SerialName("pinned_by_user_name") val pinnedByName: String = "",
    val message: PinnedText? = null,
    @SerialName("starts_at") val startsAt: String = "",
    /** Null: pinned until the stream ends. */
    @SerialName("ends_at") val endsAt: String? = null,
    @SerialName("updated_at") val updatedAt: String = "",
) {
    @Serializable
    data class PinnedText(val text: String = "")
}

/** The pinned message of [broadcasterId]'s chat, or null. `GET /chat/pins`. */
suspend fun HelixClient.getPinnedChatMessage(broadcasterId: String, moderatorId: String): PinnedChatMessage? =
    get<HelixData<PinnedChatMessage>>("chat/pins") { ids(broadcasterId, moderatorId) }.data.firstOrNull()

/**
 * Pins [messageId] for [durationSeconds] (30..1800), or until the stream ends when null. Replaces a message
 * pinned by a moderator. `PUT /chat/pins`.
 */
suspend fun HelixClient.pinChatMessage(broadcasterId: String, moderatorId: String, messageId: String, durationSeconds: Int? = null) {
    sendRaw("PUT", "chat/pins", EMPTY_REQUEST) {
        ids(broadcasterId, moderatorId)
        addQueryParameter("message_id", messageId)
        durationSeconds?.let { addQueryParameter("duration_seconds", it.coerceIn(MIN_PIN_SECONDS, MAX_PIN_SECONDS).toString()) }
    }
}

/** Sets how much longer [messageId] stays pinned, from now (null: until the stream ends). `PATCH /chat/pins`. */
suspend fun HelixClient.updatePinnedChatMessage(broadcasterId: String, moderatorId: String, messageId: String, durationSeconds: Int?) {
    sendRaw("PATCH", "chat/pins", EMPTY_REQUEST) {
        ids(broadcasterId, moderatorId)
        addQueryParameter("message_id", messageId)
        durationSeconds?.let { addQueryParameter("duration_seconds", it.coerceIn(MIN_PIN_SECONDS, MAX_PIN_SECONDS).toString()) }
    }
}

/** Unpins [messageId]. `DELETE /chat/pins`. */
suspend fun HelixClient.unpinChatMessage(broadcasterId: String, moderatorId: String, messageId: String) {
    sendRaw("DELETE", "chat/pins", null) {
        ids(broadcasterId, moderatorId)
        addQueryParameter("message_id", messageId)
    }
}

const val MIN_PIN_SECONDS = 30
const val MAX_PIN_SECONDS = 1_800

/** The body of a PUT/PATCH that carries everything in the query string. */
internal val EMPTY_REQUEST = ByteArray(0).toRequestBody(null)

private fun HttpUrl.Builder.ids(broadcasterId: String, moderatorId: String) {
    addQueryParameter("broadcaster_id", broadcasterId)
    addQueryParameter("moderator_id", moderatorId)
}

