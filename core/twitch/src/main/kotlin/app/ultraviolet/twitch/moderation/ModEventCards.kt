package app.ultraviolet.twitch.moderation

import app.ultraviolet.twitch.chat.ChatEvent
import app.ultraviolet.twitch.chat.NoticeCategory
import app.ultraviolet.twitch.live.CardMaker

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
                "blocked_term" -> "blocked term"
                "blocked_link" -> "link"
                else -> e.category?.replace('_', ' ').orEmpty().ifEmpty { "AutoMod" }
            }
            row("held-${e.messageId}", "Held for review ($why): ${e.user.display}", e.text, e.user, mapOf(HELD_MESSAGE to e.messageId))
        }
        is ModEvent.AutoModResolved -> {
            val whose = held.remove(e.messageId)?.let { "$it's held message" } ?: "a held message"
            val by = e.moderator?.display ?: "A moderator"
            when (e.status) {
                "approved" -> "$by allowed $whose"
                "denied" -> "$by denied $whose"
                "expired" -> whose.replaceFirstChar { it.uppercase() } + " expired without a decision"
                else -> null
            }?.let { row("resolved-${e.messageId}", it) }
        }
        is ModEvent.UnbanRequested -> row("unban-${e.requestId}", "${e.user.display} asks to be unbanned", e.text, e.user)
        is ModEvent.UnbanResolved -> {
            val by = e.moderator?.display ?: "A moderator"
            val whose = "${e.user.display}'s unban request"
            when (e.status.lowercase()) {
                "approved" -> "$by approved $whose"
                "denied" -> "$by denied $whose"
                "canceled" -> "${e.user.display} withdrew the unban request"
                else -> null
            }?.let { row("unban-${e.requestId}-done", it, e.resolutionText.orEmpty(), e.user) }
        }
        is ModEvent.SuspiciousMessage -> suspicious(e)
        is ModEvent.SuspicionChanged -> {
            val by = e.moderator?.display ?: "A moderator"
            val what = when (e.lowTrustStatus) {
                "active_monitoring" -> "$by is having ${e.user.display} monitored"
                "restricted" -> "$by restricted ${e.user.display}: only moderators see their messages"
                else -> "$by ended the restrictions on ${e.user.display}"
            }
            row("suspicion-${e.user.id}-${e.timestamp}", what, user = e.user)
        }
        is ModEvent.WarningAcknowledged -> row("warned-${e.user.id}-${e.timestamp}", "${e.user.display} has read the warning", user = e.user)
        is ModEvent.AutoModSettingsChanged ->
            row("automod-${e.timestamp}", "${e.moderator?.display ?: "A moderator"} changed the AutoMod settings" + e.level?.let { ": level $it" }.orEmpty())
        is ModEvent.ShieldMode ->
            row("shield-${e.active}-${now()}", "${e.moderator?.display ?: "A moderator"} turned Shield Mode ${if (e.active) "on" else "off"}")
    }

    private fun action(a: ModEvent.Action): ChatEvent.Notice? {
        // A line of chat's own tells these already (its modes, a clear, raids) or another event here does (unban requests).
        if (a.action in TOLD_ELSEWHERE) return null
        return row("log-${a.timestamp}-${a.action}-${a.target?.id.orEmpty()}-${a.messageId.orEmpty()}", describe(a), user = a.target)
    }

    /** A restricted user's message isn't in chat: it is shown here. A monitored one's is, so they are pointed out once. */
    private fun suspicious(e: ModEvent.SuspiciousMessage): ChatEvent.Notice? {
        val evader = when (e.banEvasion) {
            "likely" -> "likely evading a ban"
            "possible" -> "possibly evading a ban"
            else -> null
        }
        val why = listOfNotNull(evader, if (e.sharedBanChannelIds.isNotEmpty()) "banned in a channel that shares bans" else null)
        val because = if (why.isEmpty()) "" else why.joinToString(", ", " (", ")")
        return when {
            e.lowTrustStatus == "restricted" -> row("restricted-${e.messageId}", "Restricted: ${e.user.display}$because", e.text, e.user)
            e.lowTrustStatus == "active_monitoring" || why.isNotEmpty() -> row("monitored-${e.user.id}", "Suspicious: ${e.user.display}$because", user = e.user)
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
