package app.ultraviolet.twitch.moderation

import app.ultraviolet.twitch.text.CoreText

/** What happened in a channel's moderation, in one sentence each: for the lines in chat ([ModEventCards]) and the mod log ([ModLog]). */
object ModWords {
    private fun name(moderator: UserRef?): String = moderator?.display ?: CoreText.A_MODERATOR()

    fun held(e: ModEvent.AutoModHeld): String {
        val why = when (e.reason) {
            "blocked_term" -> CoreText.HELD_BLOCKED_TERM()
            "blocked_link" -> CoreText.HELD_LINK()
            else -> e.category?.replace('_', ' ').orEmpty().ifEmpty { "AutoMod" }
        }
        return CoreText.HELD_FOR_REVIEW(why, e.user.display)
    }

    /** [heldFrom]: who wrote it, for when the event doesn't say; null for a status that isn't an outcome. */
    fun resolved(e: ModEvent.AutoModResolved, heldFrom: String? = null): String? {
        val whose = e.user?.display?.ifBlank { null } ?: heldFrom
        val by = name(e.moderator)
        return when (e.status) {
            "approved" -> if (whose != null) CoreText.HELD_ALLOWED(by, whose) else CoreText.HELD_ALLOWED_UNKNOWN(by)
            "denied" -> if (whose != null) CoreText.HELD_DENIED(by, whose) else CoreText.HELD_DENIED_UNKNOWN(by)
            "expired" -> if (whose != null) CoreText.HELD_EXPIRED(whose) else CoreText.HELD_EXPIRED_UNKNOWN()
            else -> null
        }
    }

    fun unbanAsked(e: ModEvent.UnbanRequested): String = CoreText.UNBAN_ASKED(e.user.display)

    fun unbanResolved(e: ModEvent.UnbanResolved): String? {
        val by = name(e.moderator)
        return when (e.status.lowercase()) {
            "approved" -> CoreText.UNBAN_APPROVED(by, e.user.display)
            "denied" -> CoreText.UNBAN_DENIED(by, e.user.display)
            "canceled" -> CoreText.UNBAN_WITHDRAWN(e.user.display)
            else -> null
        }
    }

    fun suspicionChanged(e: ModEvent.SuspicionChanged): String {
        val by = name(e.moderator)
        return when (e.lowTrustStatus) {
            "active_monitoring" -> CoreText.MONITORED_BY(by, e.user.display)
            "restricted" -> CoreText.RESTRICTED_BY(by, e.user.display)
            else -> CoreText.UNRESTRICTED_BY(by, e.user.display)
        }
    }

    fun warningRead(e: ModEvent.WarningAcknowledged): String = CoreText.WARNING_READ(e.user.display)

    fun autoModSettings(e: ModEvent.AutoModSettingsChanged): String =
        e.level?.let { CoreText.AUTOMOD_CHANGED_LEVEL(name(e.moderator), it) } ?: CoreText.AUTOMOD_CHANGED(name(e.moderator))

    fun shield(e: ModEvent.ShieldMode): String = (if (e.active) CoreText.SHIELD_ON else CoreText.SHIELD_OFF)(name(e.moderator))

    /** Why Twitch points [e]'s writer out besides what moderators set: a likely ban evader, banned elsewhere. */
    private fun suspects(e: ModEvent.SuspiciousMessage): List<String> = listOfNotNull(
        when (e.banEvasion) {
            "likely" -> CoreText.EVADING_LIKELY()
            "possible" -> CoreText.EVADING_POSSIBLY()
            else -> null
        },
        if (e.sharedBanChannelIds.isNotEmpty()) CoreText.BANNED_ELSEWHERE() else null,
    )

    private fun because(e: ModEvent.SuspiciousMessage, plain: CoreText, because: CoreText): String =
        suspects(e).let { why -> if (why.isEmpty()) plain(e.user.display) else because(e.user.display, why.joinToString(", ")) }

    /** Over a restricted user's message, which only moderators get. */
    fun restricted(e: ModEvent.SuspiciousMessage): String = because(e, CoreText.RESTRICTED, CoreText.RESTRICTED_BECAUSE)

    /** That [e]'s writer is suspicious; null when nothing is said against them. */
    fun suspicious(e: ModEvent.SuspiciousMessage): String? =
        if (e.lowTrustStatus in setOf("restricted", "active_monitoring") || suspects(e).isNotEmpty()) because(e, CoreText.SUSPICIOUS, CoreText.SUSPICIOUS_BECAUSE) else null
}
