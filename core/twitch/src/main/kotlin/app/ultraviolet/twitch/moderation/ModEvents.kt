package app.ultraviolet.twitch.moderation

import app.ultraviolet.twitch.arr
import app.ultraviolet.twitch.int
import app.ultraviolet.twitch.str
import app.ultraviolet.twitch.obj
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive

/** A Twitch user as EventSub names them (id, login, display name). */
@Serializable
data class UserRef(val id: String, val login: String, val name: String) {
    /** The display name, or the login when Twitch sent no display name. */
    val display: String get() = name.ifBlank { login }
}

/**
 * What a moderator's channel sends over EventSub, parsed from the subscription types in [ModTypes]. The phone's mod log
 * keeps them as JSON ([ModLog]): a field added later needs a default, and the names in [SerialName] stay as they are.
 */
@Serializable
sealed interface ModEvent {
    val channelId: String

    /**
     * One entry of the mod log (`channel.moderate` v2). [action] is Twitch's action name (ban, timeout, delete,
     * slow, ...); the fields that apply to it are set, the others are null.
     */
    @Serializable @SerialName("action")
    data class Action(
        override val channelId: String,
        val action: String,
        val moderator: UserRef,
        /** The user the action was about (ban, timeout, delete, warn, vip, mod, raid target, ...). */
        val target: UserRef?,
        val reason: String?,
        /** Timeouts: when it ends (RFC 3339). */
        val expiresAt: String?,
        /** Deletes: the message and its text. */
        val messageId: String?,
        val messageText: String?,
        /** slow: seconds between messages. */
        val slowSeconds: Int?,
        /** followers: minutes users must have followed. */
        val followMinutes: Int?,
        /** Blocked/permitted term changes. */
        val terms: List<String>,
        /** Unban request decisions: the note to the user. */
        val moderatorMessage: String?,
        /** Shared chat: the login of the channel where it happened, when not this one. */
        val sourceChannelLogin: String?,
        val timestamp: String,
    ) : ModEvent

    /** AutoMod held a message for review (`automod.message.hold` v2). */
    @Serializable @SerialName("held")
    data class AutoModHeld(
        override val channelId: String,
        val messageId: String,
        val user: UserRef,
        val text: String,
        /** automod, blocked_term or blocked_link. */
        val reason: String,
        /** AutoMod's category (aggressive, sexual, ...), when [reason] is automod. */
        val category: String?,
        /** Severity 1..4, when [reason] is automod. */
        val level: Int?,
        val heldAt: String,
    ) : ModEvent

    /** A held message was approved, denied or expired (`automod.message.update` v2). */
    @Serializable @SerialName("resolved")
    data class AutoModResolved(
        override val channelId: String,
        val messageId: String,
        /** Lower case: approved, denied or expired. */
        val status: String,
        val moderator: UserRef?,
        /** Who wrote the message, and what. */
        val user: UserRef? = null,
        val text: String = "",
        val timestamp: String = "",
    ) : ModEvent

    /** `channel.unban_request.create`. */
    @Serializable @SerialName("unban_asked")
    data class UnbanRequested(
        override val channelId: String,
        val requestId: String,
        val user: UserRef,
        val text: String,
        val createdAt: String,
    ) : ModEvent

    /** `channel.unban_request.resolve`: approved, denied or canceled. */
    @Serializable @SerialName("unban_resolved")
    data class UnbanResolved(
        override val channelId: String,
        val requestId: String,
        val user: UserRef,
        val moderator: UserRef?,
        val status: String,
        val resolutionText: String?,
        val timestamp: String = "",
    ) : ModEvent

    /** A message from a user Twitch flags as suspicious (`channel.suspicious_user.message`). */
    @Serializable @SerialName("suspicious")
    data class SuspiciousMessage(
        override val channelId: String,
        val user: UserRef,
        /** none, active_monitoring or restricted. */
        val lowTrustStatus: String,
        /** manually_added, ban_evader, banned_in_shared_channel. */
        val types: List<String>,
        /** unknown, possible or likely. */
        val banEvasion: String,
        val sharedBanChannelIds: List<String>,
        val messageId: String,
        val text: String,
        val timestamp: String,
    ) : ModEvent

    /** A moderator changed how a suspicious user is treated (`channel.suspicious_user.update`). */
    @Serializable @SerialName("suspicion")
    data class SuspicionChanged(override val channelId: String, val user: UserRef, val moderator: UserRef?, val lowTrustStatus: String, val timestamp: String) :
        ModEvent

    /** A warned user has read the warning and may chat again (`channel.warning.acknowledge`). */
    @Serializable @SerialName("warning_read")
    data class WarningAcknowledged(override val channelId: String, val user: UserRef, val timestamp: String) : ModEvent

    /** `automod.settings.update`; [level] is null when the categories are set one by one. */
    @Serializable @SerialName("automod_settings")
    data class AutoModSettingsChanged(override val channelId: String, val moderator: UserRef?, val level: Int?, val timestamp: String) : ModEvent

    /** `channel.shield_mode.begin` / `.end`. */
    @Serializable @SerialName("shield")
    data class ShieldMode(override val channelId: String, val active: Boolean, val moderator: UserRef?, val timestamp: String = "") : ModEvent
}

/** The EventSub types the mod toolkit subscribes to, with their versions. */
object ModTypes {
    const val MODERATE = "channel.moderate"
    const val AUTOMOD_HOLD = "automod.message.hold"
    const val AUTOMOD_UPDATE = "automod.message.update"
    const val UNBAN_REQUEST_CREATE = "channel.unban_request.create"
    const val UNBAN_REQUEST_RESOLVE = "channel.unban_request.resolve"
    const val SUSPICIOUS_MESSAGE = "channel.suspicious_user.message"
    const val SHIELD_BEGIN = "channel.shield_mode.begin"
    const val SHIELD_END = "channel.shield_mode.end"

    /** type to version; all take broadcaster_user_id + moderator_user_id as condition. */
    val all: Map<String, String> = linkedMapOf(
        MODERATE to "2",
        AUTOMOD_HOLD to "2",
        AUTOMOD_UPDATE to "2",
        UNBAN_REQUEST_CREATE to "1",
        UNBAN_REQUEST_RESOLVE to "1",
        SUSPICIOUS_MESSAGE to "1",
        SHIELD_BEGIN to "1",
        SHIELD_END to "1",
    )

    /**
     * Of [all], what fills the queues that wait for a moderator (held messages, unban requests, suspicious users): all that
     * is listened to where many channels are followed at once.
     */
    val queues: Map<String, String> =
        all.filterKeys { it in setOf(AUTOMOD_HOLD, AUTOMOD_UPDATE, UNBAN_REQUEST_CREATE, UNBAN_REQUEST_RESOLVE, SUSPICIOUS_MESSAGE) }

    const val SUSPICIOUS_UPDATE = "channel.suspicious_user.update"
    const val WARNING_ACKNOWLEDGE = "channel.warning.acknowledge"
    const val AUTOMOD_SETTINGS = "automod.settings.update"

    /** More of them, for the lines in chat (stream.ChannelChanges asks for these) and the mod log. */
    val chatOnly: Map<String, String> = linkedMapOf(SUSPICIOUS_UPDATE to "1", WARNING_ACKNOWLEDGE to "1", AUTOMOD_SETTINGS to "1")
}

/** Turns the `event` object of a mod-related EventSub notification into a [ModEvent]; null for other types. */
object ModEventParser {
    fun parse(type: String, e: JsonObject, timestamp: String): ModEvent? {
        val channel = e.str("broadcaster_user_id") ?: return null
        return when (type) {
            ModTypes.MODERATE -> action(channel, e, timestamp)
            ModTypes.AUTOMOD_HOLD -> ModEvent.AutoModHeld(
                channelId = channel,
                messageId = e.str("message_id") ?: return null,
                user = e.user("user"),
                text = e.obj("message")?.str("text").orEmpty(),
                reason = e.str("reason") ?: "automod",
                category = e.obj("automod")?.str("category"),
                level = e.obj("automod")?.int("level"),
                heldAt = e.str("held_at") ?: timestamp,
            )
            ModTypes.AUTOMOD_UPDATE -> ModEvent.AutoModResolved(
                channelId = channel,
                messageId = e.str("message_id") ?: return null,
                // The docs list "Approved"/"Denied"/"Expired" but their example sends "approved".
                status = (e.str("status") ?: "").lowercase(),
                moderator = e.userOrNull("moderator_user"),
                user = e.userOrNull("user"),
                text = e.obj("message")?.str("text").orEmpty(),
                timestamp = timestamp,
            )
            ModTypes.UNBAN_REQUEST_CREATE -> ModEvent.UnbanRequested(
                channelId = channel,
                requestId = e.str("id") ?: return null,
                user = e.user("user"),
                text = e.str("text").orEmpty(),
                createdAt = e.str("created_at") ?: timestamp,
            )
            ModTypes.UNBAN_REQUEST_RESOLVE -> ModEvent.UnbanResolved(
                channelId = channel,
                requestId = e.str("id") ?: return null,
                user = e.user("user"),
                moderator = e.userOrNull("moderator_user"),
                status = e.str("status").orEmpty(),
                resolutionText = e.str("resolution_text"),
                timestamp = timestamp,
            )
            ModTypes.SUSPICIOUS_MESSAGE -> {
                val message = e.obj("message")
                ModEvent.SuspiciousMessage(
                    channelId = channel,
                    user = e.user("user"),
                    lowTrustStatus = e.str("low_trust_status") ?: "none",
                    types = e.strings("types"),
                    banEvasion = e.str("ban_evasion_evaluation") ?: "unknown",
                    sharedBanChannelIds = e.strings("shared_ban_channel_ids"),
                    messageId = message?.str("message_id").orEmpty(),
                    text = message?.str("text").orEmpty(),
                    timestamp = timestamp,
                )
            }
            ModTypes.SUSPICIOUS_UPDATE ->
                ModEvent.SuspicionChanged(channel, e.user("user"), e.userOrNull("moderator_user"), e.str("low_trust_status") ?: "none", timestamp)
            ModTypes.WARNING_ACKNOWLEDGE -> ModEvent.WarningAcknowledged(channel, e.user("user"), timestamp)
            ModTypes.AUTOMOD_SETTINGS -> ModEvent.AutoModSettingsChanged(channel, e.userOrNull("moderator_user"), e.int("overall_level"), timestamp)
            ModTypes.SHIELD_BEGIN -> ModEvent.ShieldMode(channel, true, e.userOrNull("moderator_user"), timestamp)
            ModTypes.SHIELD_END -> ModEvent.ShieldMode(channel, false, e.userOrNull("moderator_user"), timestamp)
            else -> null
        }
    }

    private fun action(channel: String, e: JsonObject, timestamp: String): ModEvent.Action {
        val action = e.str("action").orEmpty()
        // Twitch puts the details in a field named after the action (shared_chat_* reuse the ban/timeout/... shapes);
        // term changes share one field, unban decisions too, and some actions have none (emoteonly, slowoff, clear, ...).
        val detail = e.obj(action) ?: when (action) {
            "add_blocked_term", "add_permitted_term", "remove_blocked_term", "remove_permitted_term" -> e.obj("automod_terms")
            "approve_unban_request", "deny_unban_request" -> e.obj("unban_request")
            else -> null
        }
        val source = e.str("source_broadcaster_user_id")
        return ModEvent.Action(
            channelId = channel,
            action = action,
            moderator = e.user("moderator_user"),
            target = detail?.userOrNull("user"),
            reason = detail?.str("reason"),
            expiresAt = detail?.str("expires_at"),
            messageId = detail?.str("message_id"),
            messageText = detail?.str("message_body"),
            slowSeconds = e.obj("slow")?.int("wait_time_seconds"),
            followMinutes = e.obj("followers")?.int("follow_duration_minutes"),
            terms = e.obj("automod_terms")?.strings("terms").orEmpty(),
            moderatorMessage = e.obj("unban_request")?.str("moderator_message"),
            sourceChannelLogin = if (source != null && source != channel) e.str("source_broadcaster_user_login") else null,
            timestamp = timestamp,
        )
    }

    private fun JsonObject.user(prefix: String) =
        UserRef(str("${prefix}_id").orEmpty(), str("${prefix}_login").orEmpty(), str("${prefix}_name").orEmpty())

    private fun JsonObject.userOrNull(prefix: String) = str("${prefix}_id")?.let { user(prefix) }

    private fun JsonObject.strings(key: String): List<String> = arr(key).mapNotNull { it.jsonPrimitive.contentOrNull }
}
