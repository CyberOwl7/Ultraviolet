package app.ultraviolet.twitch.moderation

import kotlinx.serialization.json.Json
import java.time.Instant

/** What a mod log entry is about, to show only some of them. */
enum class ModLogKind {
    /** Bans, timeouts, warnings, unban requests, suspicious marks, VIPs and moderators. */
    Users,
    /** Deleted messages and a cleared chat. */
    Messages,
    /** Held messages, blocked and permitted terms, AutoMod's settings. */
    AutoMod,
    /** Chat modes, shield mode, raids and whatever else. */
    Channel,
}

/**
 * One entry of the mod log. [id] is the same whenever the same event arrives (EventSub may repeat itself, and two screens
 * can listen); [targetId]: the user it is about.
 */
data class ModLogEntry(val id: String, val atMillis: Long, val kind: ModLogKind, val targetId: String?, val event: ModEvent)

/** Which events belong in the mod log, and as what. */
object ModLog {
    private val json = Json { ignoreUnknownKeys = true }

    /** [e] as an entry; null for what isn't one or comes as another event too. */
    fun entry(e: ModEvent, now: Long = System.currentTimeMillis()): ModLogEntry? {
        fun made(id: String, at: String, kind: ModLogKind, target: UserRef?) =
            ModLogEntry(e.channelId + ":" + id, millis(at) ?: now, kind, target?.id?.ifEmpty { null }, e)
        return when (e) {
            is ModEvent.Action ->
                if (e.action in ModEventCards.TOLD_ELSEWHERE) null
                else made("${e.action}-${e.timestamp}-${e.target?.id.orEmpty()}-${e.messageId ?: e.terms.joinToString()}", e.timestamp, kindOf(e.action), e.target)
            is ModEvent.AutoModHeld -> made("held-${e.messageId}", e.heldAt, ModLogKind.AutoMod, e.user)
            is ModEvent.AutoModResolved -> if (ModWords.resolved(e) == null) null else made("resolved-${e.messageId}", e.timestamp, ModLogKind.AutoMod, e.user)
            is ModEvent.UnbanRequested -> made("unban-${e.requestId}", e.createdAt, ModLogKind.Users, e.user)
            is ModEvent.UnbanResolved -> if (ModWords.unbanResolved(e) == null) null else made("unban-${e.requestId}-done", e.timestamp, ModLogKind.Users, e.user)
            is ModEvent.SuspicionChanged -> made("suspicion-${e.user.id}-${e.timestamp}", e.timestamp, ModLogKind.Users, e.user)
            is ModEvent.WarningAcknowledged -> made("warned-${e.user.id}-${e.timestamp}", e.timestamp, ModLogKind.Users, e.user)
            is ModEvent.AutoModSettingsChanged -> made("automod-${e.timestamp}", e.timestamp, ModLogKind.AutoMod, null)
            is ModEvent.ShieldMode -> made("shield-${e.active}-${e.timestamp}", e.timestamp, ModLogKind.Channel, null)
            // Once for each user and each thing Twitch says about them, not for every message.
            is ModEvent.SuspiciousMessage ->
                if (ModWords.suspicious(e) == null) null
                else made("suspect-${e.user.id}-${e.lowTrustStatus}-${e.banEvasion}-${e.sharedBanChannelIds.isNotEmpty()}", e.timestamp, ModLogKind.Users, e.user)
        }
    }

    private fun millis(at: String): Long? = runCatching { Instant.parse(at).toEpochMilli() }.getOrNull()

    private fun kindOf(action: String): ModLogKind = when (action.removePrefix("shared_chat_")) {
        "ban", "timeout", "unban", "untimeout", "warn", "vip", "unvip", "mod", "unmod" -> ModLogKind.Users
        "delete", "clear" -> ModLogKind.Messages
        "add_blocked_term", "remove_blocked_term", "add_permitted_term", "remove_permitted_term" -> ModLogKind.AutoMod
        else -> ModLogKind.Channel
    }

    /** An entry's sentence, and someone's own words that go with it (null: none). [describe]: an action's sentence. */
    fun words(e: ModEvent, describe: (ModEvent.Action) -> String): Pair<String, String?> = when (e) {
        is ModEvent.Action -> describe(e) to null
        is ModEvent.AutoModHeld -> ModWords.held(e) to e.text
        is ModEvent.AutoModResolved -> ModWords.resolved(e).orEmpty() to e.text
        is ModEvent.UnbanRequested -> ModWords.unbanAsked(e) to e.text
        is ModEvent.UnbanResolved -> ModWords.unbanResolved(e).orEmpty() to e.resolutionText
        is ModEvent.SuspicionChanged -> ModWords.suspicionChanged(e) to null
        is ModEvent.WarningAcknowledged -> ModWords.warningRead(e) to null
        is ModEvent.AutoModSettingsChanged -> ModWords.autoModSettings(e) to null
        is ModEvent.ShieldMode -> ModWords.shield(e) to null
        is ModEvent.SuspiciousMessage -> ModWords.suspicious(e).orEmpty() to e.text
    }.let { (text, detail) -> text to detail?.takeIf { it.isNotBlank() } }

    /** The user [e] is about, if it is about one. */
    fun about(e: ModEvent): UserRef? = when (e) {
        is ModEvent.Action -> e.target
        is ModEvent.AutoModHeld -> e.user
        is ModEvent.AutoModResolved -> e.user
        is ModEvent.UnbanRequested -> e.user
        is ModEvent.UnbanResolved -> e.user
        is ModEvent.SuspicionChanged -> e.user
        is ModEvent.WarningAcknowledged -> e.user
        is ModEvent.SuspiciousMessage -> e.user
        is ModEvent.AutoModSettingsChanged, is ModEvent.ShieldMode -> null
    }?.takeIf { it.id.isNotEmpty() }

    fun encode(e: ModEvent): String = json.encodeToString(ModEvent.serializer(), e)

    /** Null for what no longer reads (written by another version). */
    fun decode(text: String): ModEvent? = runCatching { json.decodeFromString(ModEvent.serializer(), text) }.getOrNull()
}
