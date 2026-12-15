package app.ultraviolet.twitch.eventsub

import app.ultraviolet.twitch.TwitchJson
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
            val metadata = root["metadata"]?.jsonObject ?: JsonObject(emptyMap())
            val payload = root["payload"]?.jsonObject ?: JsonObject(emptyMap())
            val type = metadata.string("message_type") ?: ""
            return when (type) {
                "session_welcome", "session_reconnect" -> {
                    val session = payload["session"]!!.jsonObject
                    if (type == "session_welcome") {
                        Welcome(
                            session.string("id")!!,
                            session["keepalive_timeout_seconds"]?.jsonPrimitive?.intOrNull ?: 10,
                        )
                    } else {
                        Reconnect(session.string("reconnect_url")!!)
                    }
                }
                "session_keepalive" -> Keepalive
                "notification" -> {
                    val sub = payload["subscription"]!!.jsonObject
                    Notification(
                        messageId = metadata.string("message_id") ?: "",
                        timestamp = metadata.string("message_timestamp") ?: "",
                        subscriptionType = sub.string("type") ?: "",
                        condition = sub.conditionMap(),
                        event = payload["event"]?.jsonObject ?: JsonObject(emptyMap()),
                    )
                }
                "revocation" -> {
                    val sub = payload["subscription"]!!.jsonObject
                    Revocation(sub.string("type") ?: "", sub.string("status") ?: "", sub.conditionMap())
                }
                else -> Unknown(type)
            }
        }

        private fun JsonObject.string(key: String): String? = this[key]?.jsonPrimitive?.contentOrNull

        private fun JsonObject.conditionMap(): Map<String, String> =
            (this["condition"]?.jsonObject ?: JsonObject(emptyMap()))
                .mapNotNull { (k, v) -> v.jsonPrimitive.contentOrNull?.let { k to it } }
                .toMap()
    }
}

/** An EventSub subscription type with its condition, e.g. channel.chat.message for one channel. */
data class SubscriptionSpec(val type: String, val version: String, val condition: Map<String, String>) {
    /** True when a notification with this type and condition belongs to this subscription. */
    fun matches(type: String, condition: Map<String, String>): Boolean =
        type == this.type && this.condition.all { (k, v) -> condition[k] == v }
}
