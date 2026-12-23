package app.ultraviolet.twitch.eventsub

import app.ultraviolet.twitch.TwitchJson
import app.ultraviolet.twitch.obj
import app.ultraviolet.twitch.str
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** One frame from the EventSub WebSocket: https://dev.twitch.tv/docs/eventsub/websocket-reference/ */
sealed interface EventSubMessage {
    data class Welcome(val sessionId: String, val keepaliveTimeoutSeconds: Int) : EventSubMessage
    data object Keepalive : EventSubMessage
    data class Notification(
        val messageId: String,
        val timestamp: String,
        val subscriptionType: String,
        val condition: Map<String, String>,
        val event: JsonObject,
    ) : EventSubMessage
    data class Reconnect(val reconnectUrl: String) : EventSubMessage
    data class Revocation(val subscriptionType: String, val status: String, val condition: Map<String, String>) :
        EventSubMessage
    data class Unknown(val type: String) : EventSubMessage

    companion object {
        fun parse(text: String): EventSubMessage {
            val root = TwitchJson.parseToJsonElement(text).jsonObject
            val metadata = root.obj("metadata") ?: JsonObject(emptyMap())
            val payload = root.obj("payload") ?: JsonObject(emptyMap())
            return when (val type = metadata.str("message_type").orEmpty()) {
                "session_welcome" -> {
                    val session = payload.obj("session")!!
                    Welcome(session.str("id")!!, session["keepalive_timeout_seconds"]?.jsonPrimitive?.intOrNull ?: 10)
                }
                "session_reconnect" -> Reconnect(payload.obj("session")!!.str("reconnect_url")!!)
                "session_keepalive" -> Keepalive
                "notification" -> {
                    val sub = payload.obj("subscription")!!
                    Notification(
                        messageId = metadata.str("message_id").orEmpty(),
                        timestamp = metadata.str("message_timestamp").orEmpty(),
                        subscriptionType = sub.str("type").orEmpty(),
                        condition = sub.conditionMap(),
                        event = payload.obj("event") ?: JsonObject(emptyMap()),
                    )
                }
                "revocation" -> {
                    val sub = payload.obj("subscription")!!
                    Revocation(sub.str("type").orEmpty(), sub.str("status").orEmpty(), sub.conditionMap())
                }
                else -> Unknown(type)
            }
        }

        private fun JsonObject.conditionMap(): Map<String, String> =
            obj("condition").orEmpty().mapNotNull { (k, v) -> v.jsonPrimitive.contentOrNull?.let { k to it } }.toMap()
    }
}

/** An EventSub subscription type with its condition, e.g. channel.chat.message for one channel. */
data class SubscriptionSpec(val type: String, val version: String, val condition: Map<String, String>) {
    /** True when a notification with this type and condition belongs to this subscription. */
    fun matches(type: String, condition: Map<String, String>): Boolean =
        type == this.type && this.condition.all { (k, v) -> condition[k] == v }
}
