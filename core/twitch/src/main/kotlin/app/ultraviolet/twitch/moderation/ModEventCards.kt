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
    /** Who wrote the messages AutoMod holds, for when what became of one comes without a name. Bounded. */
    private val held = object : LinkedHashMap<String, String>() {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>?) = size > HELD
    }

    @Synchronized
    fun of(e: ModEvent): ChatEvent.Notice? = when (e) {
        is ModEvent.Action -> action(e)
        is ModEvent.AutoModHeld -> {
            held[e.messageId] = e.user.display
            row("held-${e.messageId}", ModWords.held(e), e.text, e.user, mapOf(HELD_MESSAGE to e.messageId))
        }
        is ModEvent.AutoModResolved -> {
            val whose = held.remove(e.messageId)
            ModWords.resolved(e, whose)?.let { row("resolved-${e.messageId}", it) }
        }
        is ModEvent.UnbanRequested -> row("unban-${e.requestId}", ModWords.unbanAsked(e), e.text, e.user)
        is ModEvent.UnbanResolved -> ModWords.unbanResolved(e)?.let { row("unban-${e.requestId}-done", it, e.resolutionText.orEmpty(), e.user) }
        is ModEvent.SuspiciousMessage -> suspicious(e)
        is ModEvent.SuspicionChanged -> row("suspicion-${e.user.id}-${e.timestamp}", ModWords.suspicionChanged(e), user = e.user)
        is ModEvent.WarningAcknowledged -> row("warned-${e.user.id}-${e.timestamp}", ModWords.warningRead(e), user = e.user)
        is ModEvent.AutoModSettingsChanged -> row("automod-${e.timestamp}", ModWords.autoModSettings(e))
        is ModEvent.ShieldMode -> row("shield-${e.active}-${now()}", ModWords.shield(e))
    }

    private fun action(a: ModEvent.Action): ChatEvent.Notice? {
        // Another event here tells these.
        if (a.action in TOLD_ELSEWHERE) return null
        return row("log-${a.timestamp}-${a.action}-${a.target?.id.orEmpty()}-${a.messageId.orEmpty()}", describe(a), user = a.target)
    }

    /** A restricted user's message isn't in chat: it is shown here. A monitored one's is, so they are pointed out once. */
    private fun suspicious(e: ModEvent.SuspiciousMessage): ChatEvent.Notice? =
        if (e.lowTrustStatus == "restricted") row("restricted-${e.messageId}", ModWords.restricted(e), e.text, e.user)
        else ModWords.suspicious(e)?.let { row("monitored-${e.user.id}", it, user = e.user) }

    private fun row(id: String, text: String, detail: String = "", user: UserRef? = null, params: Map<String, String> = emptyMap()) = card(
        NoticeCategory.MODERATION, id, text, detail,
        userId = user?.id.orEmpty(), login = user?.login.orEmpty(), name = user?.display.orEmpty(), params = params,
    )

    companion object {
        /** In a held message's NoticeInfo.params: its ID, to allow or deny it from its row. */
        const val HELD_MESSAGE = "held_message"
        private const val HELD = 300
        internal val TOLD_ELSEWHERE = setOf("approve_unban_request", "deny_unban_request")
    }
}
