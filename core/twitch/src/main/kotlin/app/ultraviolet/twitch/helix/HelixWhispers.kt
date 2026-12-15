package app.ultraviolet.twitch.helix

import app.ultraviolet.twitch.eventsub.SubscriptionSpec
import app.ultraviolet.twitch.str
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put

// Whispers: scope user:manage:whispers (requested at login since the start, so nobody has to log in again). Twitch
// sends a whisper only from an account with a verified phone number, and limits new recipients per day; its refusal
// text says which (TwitchApiException's message).

/** Sends [message] (up to 500 characters for a new recipient, 10,000 otherwise) to [toUserId]. `POST /whispers`. */
suspend fun HelixClient.sendWhisper(fromUserId: String, toUserId: String, message: String) {
    val body = buildJsonObject { put("message", message.take(10_000)) }
    sendRaw("POST", "whispers", body.toBody()) {
        addQueryParameter("from_user_id", fromUserId)
        addQueryParameter("to_user_id", toUserId)
    }
}

/** A whisper the user received (EventSub `user.whisper.message`). */
data class Whisper(
    val id: String,
    val fromId: String,
    val fromLogin: String,
    val fromName: String,
    val toId: String,
    val text: String,
)

object WhisperEvents {
    const val TYPE = "user.whisper.message"

    /** Whispers to [userId] while collected. */
    fun spec(userId: String) = SubscriptionSpec(TYPE, "1", mapOf("user_id" to userId))

    /** The whisper in a `user.whisper.message` event; null without a sender or text. */
    fun parse(event: JsonObject): Whisper? {
        val from = event.str("from_user_id") ?: return null
        val text = event["whisper"]?.let { runCatching { it.jsonObject }.getOrNull() }?.str("text") ?: return null
        val login = event.str("from_user_login").orEmpty()
        return Whisper(
            id = event.str("whisper_id").orEmpty(),
            fromId = from,
            fromLogin = login,
            fromName = event.str("from_user_name")?.ifBlank { null } ?: login,
            toId = event.str("to_user_id").orEmpty(),
            text = text,
        )
    }
}
