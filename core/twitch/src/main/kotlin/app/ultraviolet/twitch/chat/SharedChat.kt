package app.ultraviolet.twitch.chat

import app.ultraviolet.twitch.eventsub.SubscriptionSpec
import app.ultraviolet.twitch.helix.HelixClient
import app.ultraviolet.twitch.helix.HelixData
import app.ultraviolet.twitch.objects
import app.ultraviolet.twitch.str
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject

/**
 * A Shared Chat session: up to six channels whose chats are joined into one. Messages from the other channels arrive
 * in this channel's chat with their source channel set (EventSub `source_broadcaster_user_id`, IRC `source-room-id`).
 */
data class SharedChatSession(
    val sessionId: String,
    val hostId: String,
    val participants: List<Participant>,
) {
    /** [login] and [name] are empty when only the ID is known (Helix's session endpoint gives IDs only). */
    data class Participant(val id: String, val login: String = "", val name: String = "")

    val participantIds: List<String> get() = participants.map { it.id }

    companion object {
        /** What a change of the session from [before] to [now] is as a line for chat, or null when nobody came or went. */
        fun changeText(before: SharedChatSession?, now: SharedChatSession?): String? {
            fun names(list: List<Participant>) = list.map { it.name.ifBlank { it.login } }.filter { it.isNotBlank() }.joinToString(", ")
            if (now == null) return "Shared Chat ended"
            if (before == null || before.sessionId != now.sessionId) return "Shared Chat: " + names(now.participants).ifEmpty { "several channels" }
            val joined = names(now.participants.filter { it.id !in before.participantIds })
            val left = names(before.participants.filter { it.id !in now.participantIds })
            return listOfNotNull(
                joined.takeIf { it.isNotEmpty() }?.let { "$it joined the Shared Chat" },
                left.takeIf { it.isNotEmpty() }?.let { "$it left the Shared Chat" },
            ).joinToString("; ").ifEmpty { null }
        }
    }
}

/**
 * EventSub `channel.shared_chat.begin` / `.update` / `.end` (version 1, condition `broadcaster_user_id`). Twitch's
 * reference lists these as needing no authorization, so a viewer's token may subscribe to them for any channel.
 */
object SharedChatEvents {
    const val BEGIN = "channel.shared_chat.begin"
    const val UPDATE = "channel.shared_chat.update"
    const val END = "channel.shared_chat.end"
    val types = listOf(BEGIN, UPDATE, END)

    fun specs(channelId: String): List<SubscriptionSpec> =
        types.map { SubscriptionSpec(it, "1", mapOf("broadcaster_user_id" to channelId)) }

    /** The session after a begin/update, null after an end. */
    fun parse(type: String, event: JsonObject): SharedChatSession? {
        if (type == END) return null
        return SharedChatSession(
            sessionId = event.str("session_id") ?: "",
            hostId = event.str("host_broadcaster_user_id") ?: "",
            participants = event.objects("participants").map { p ->
                SharedChatSession.Participant(
                    id = p.str("broadcaster_user_id") ?: "",
                    login = p.str("broadcaster_user_login") ?: "",
                    name = p.str("broadcaster_user_name") ?: "",
                )
            }.filter { it.id.isNotEmpty() },
        )
    }
}

@Serializable
internal data class HelixSharedChatSession(
    @SerialName("session_id") val sessionId: String = "",
    @SerialName("host_broadcaster_id") val hostId: String = "",
    val participants: List<HelixParticipant> = emptyList(),
) {
    @Serializable
    data class HelixParticipant(@SerialName("broadcaster_id") val broadcasterId: String = "")
}

/** The Shared Chat session [broadcasterId] is in right now, or null. `GET /shared_chat/session`, no scope needed. */
suspend fun HelixClient.getSharedChatSession(broadcasterId: String): SharedChatSession? =
    get<HelixData<HelixSharedChatSession>>("shared_chat/session") { addQueryParameter("broadcaster_id", broadcasterId) }
        .data.firstOrNull()?.let { s ->
            SharedChatSession(s.sessionId, s.hostId, s.participants.map { SharedChatSession.Participant(it.broadcasterId) })
        }
