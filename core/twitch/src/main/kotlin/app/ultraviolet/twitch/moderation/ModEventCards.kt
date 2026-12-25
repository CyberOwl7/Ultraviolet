package app.ultraviolet.twitch.moderation

import app.ultraviolet.twitch.chat.ChatEvent
import app.ultraviolet.twitch.chat.NoticeCategory
import app.ultraviolet.twitch.live.CardMaker
import app.ultraviolet.twitch.text.CoreText

/**
 * Rows for one channel's chat about its moderation, for its moderators: what the mod log, the AutoMod queue and the other
 * lists get, as it happens. [describe]: a mod log entry in words (as the log shows it). Keep one per open chat.
 */
class ModEventCards(channelId: String, now: () -> Long = System::currentTimeMillis, private val describe: (ModEvent.Action) -> String) :
    CardMaker(channelId, now) {
    /** Who wrote the messages AutoMod holds: what became of one comes without a name. Bounded. */
    private val held = object : LinkedHashMap<String, String>() {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>?) = size > HELD
    }

    @Synchronized
    fun of(e: ModEvent): ChatEvent.Notice? = when (e) {
        is ModEvent.Action -> action(e)
        is ModEvent.AutoModHeld -> {
            held[e.messageId] = e.user.display
            val why = when (e.reason) {
                "blocked_term" -> CoreText.HELD_BLOCKED_TERM()
                "blocked_link" -> CoreText.HELD_LINK()
                else -> e.category?.replace('_', ' ').orEmpty().ifEmpty { "AutoMod" }
            }
            row("held-${e.messageId}", CoreText.HELD_FOR_REVIEW(why, e.user.display), e.text, e.user, mapOf(HELD_MESSAGE to e.messageId))
        }
        is ModEvent.AutoModResolved -> {
            val whose = held.remove(e.messageId)
            val by = name(e.moderator)
            when (e.status) {
                "approved" -> if (whose != null) CoreText.HELD_ALLOWED(by, whose) else CoreText.HELD_ALLOWED_UNKNOWN(by)
                "denied" -> if (whose != null) CoreText.HELD_DENIED(by, whose) else CoreText.HELD_DENIED_UNKNOWN(by)
                "expired" -> if (whose != null) CoreText.HELD_EXPIRED(whose) else CoreText.HELD_EXPIRED_UNKNOWN()
                else -> null
            }?.let { row("resolved-${e.messageId}", it) }
        }
        is ModEvent.UnbanRequested -> row("unban-${e.requestId}", CoreText.UNBAN_ASKED(e.user.display), e.text, e.user)
        is ModEvent.UnbanResolved -> {
            val by = name(e.moderator)
            when (e.status.lowercase()) {
                "approved" -> CoreText.UNBAN_APPROVED(by, e.user.display)
                "denied" -> CoreText.UNBAN_DENIED(by, e.user.display)
                "canceled" -> CoreText.UNBAN_WITHDRAWN(e.user.display)
                else -> null
            }?.let { row("unban-${e.requestId}-done", it, e.resolutionText.orEmpty(), e.user) }
        }
        is ModEvent.SuspiciousMessage -> suspicious(e)
        is ModEvent.SuspicionChanged -> {
            val by = name(e.moderator)
            val what = when (e.lowTrustStatus) {
                "active_monitoring" -> CoreText.MONITORED_BY(by, e.user.display)
                "restricted" -> CoreText.RESTRICTED_BY(by, e.user.display)
                else -> CoreText.UNRESTRICTED_BY(by, e.user.display)
            }
            row("suspicion-${e.user.id}-${e.timestamp}", what, user = e.user)
        }
        is ModEvent.WarningAcknowledged -> row("warned-${e.user.id}-${e.timestamp}", CoreText.WARNING_READ(e.user.display), user = e.user)
        is ModEvent.AutoModSettingsChanged ->
            row("automod-${e.timestamp}", e.level?.let { CoreText.AUTOMOD_CHANGED_LEVEL(name(e.moderator), it) } ?: CoreText.AUTOMOD_CHANGED(name(e.moderator)))
        is ModEvent.ShieldMode ->
            row("shield-${e.active}-${now()}", (if (e.active) CoreText.SHIELD_ON else CoreText.SHIELD_OFF)(name(e.moderator)))
    }

    private fun name(moderator: UserRef?): String = moderator?.display ?: CoreText.A_MODERATOR()

    private fun action(a: ModEvent.Action): ChatEvent.Notice? {
        // A line of chat's own tells these already (its modes, a clear, raids) or another event here does (unban requests).
        if (a.action in TOLD_ELSEWHERE) return null
        return row("log-${a.timestamp}-${a.action}-${a.target?.id.orEmpty()}-${a.messageId.orEmpty()}", describe(a), user = a.target)
    }

    /** A restricted user's message isn't in chat: it is shown here. A monitored one's is, so they are pointed out once. */
    private fun suspicious(e: ModEvent.SuspiciousMessage): ChatEvent.Notice? {
        val evader = when (e.banEvasion) {
            "likely" -> CoreText.EVADING_LIKELY()
            "possible" -> CoreText.EVADING_POSSIBLY()
            else -> null
        }
        val why = listOfNotNull(evader, if (e.sharedBanChannelIds.isNotEmpty()) CoreText.BANNED_ELSEWHERE() else null)
        fun text(plain: CoreText, because: CoreText) = if (why.isEmpty()) plain(e.user.display) else because(e.user.display, why.joinToString(", "))
        return when {
            e.lowTrustStatus == "restricted" -> row("restricted-${e.messageId}", text(CoreText.RESTRICTED, CoreText.RESTRICTED_BECAUSE), e.text, e.user)
            e.lowTrustStatus == "active_monitoring" || why.isNotEmpty() -> row("monitored-${e.user.id}", text(CoreText.SUSPICIOUS, CoreText.SUSPICIOUS_BECAUSE), user = e.user)
            else -> null
        }
    }

    private fun row(id: String, text: String, detail: String = "", user: UserRef? = null, params: Map<String, String> = emptyMap()) = card(
        NoticeCategory.MODERATION, id, text, detail,
        userId = user?.id.orEmpty(), login = user?.login.orEmpty(), name = user?.display.orEmpty(), params = params,
    )

    companion object {
        /** In a held message's NoticeInfo.params: its ID, to allow or deny it from its row. */
        const val HELD_MESSAGE = "held_message"
        private const val HELD = 300
        private val TOLD_ELSEWHERE = setOf(
            "slow", "slowoff", "followers", "followersoff", "subscribers", "subscribersoff", "emoteonly", "emoteonlyoff",
            "uniquechat", "uniquechatoff", "clear", "raid", "unraid", "approve_unban_request", "deny_unban_request",
        )
    }
}
