package app.ultraviolet.chat

import android.os.SystemClock
import app.ultraviolet.mod.ModRoles
import app.ultraviolet.session.SessionStore
import app.ultraviolet.twitch.catching
import app.ultraviolet.twitch.chat.ChatEvent
import app.ultraviolet.twitch.chat.ChatMessage
import app.ultraviolet.twitch.helix.HelixClient
import app.ultraviolet.twitch.helix.getChatSettings
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import javax.inject.Inject
import javax.inject.Singleton

/** One channel's slow mode as it is for the user. Times are SystemClock.elapsedRealtime. */
data class SlowMode(
    /** How long to wait between two messages; 0: slow mode is off. */
    val seconds: Int = 0,
    /** Twitch doesn't slow the streamer, moderators and VIPs down. */
    val exempt: Boolean = false,
    val lastSentAt: Long? = null,
    /** Twitch turned a message down and said to wait until then. */
    val refusedUntil: Long? = null,
) {
    /** The time between messages that counts for the user; 0: none. */
    val applies: Int get() = if (exempt) 0 else seconds

    /** How long (ms) until the user can write again; 0: now. */
    fun waitMs(now: Long): Long {
        if (applies == 0) return 0
        val next = maxOf(lastSentAt?.plus(seconds * 1_000L) ?: 0L, refusedUntil ?: 0L)
        return (next - now).coerceIn(0, MAX_WAIT_MS)
    }

    /** The user's message was seen in chat at [now], wherever they sent it from. */
    fun seen(message: ChatMessage, now: Long): SlowMode = copy(
        exempt = message.badges.any { it.setId in EXEMPT_BADGES },
        // The app's own is counted from when it was sent, a moment before.
        lastSentAt = lastSentAt?.takeIf { now - it < ECHO_MS } ?: now,
    )

    companion object {
        private val EXEMPT_BADGES = setOf("broadcaster", "moderator", "lead_moderator", "vip", "staff", "admin", "global_mod")
        private const val ECHO_MS = 5_000L
        private const val MAX_WAIT_MS = 10 * 60_000L

        /** The seconds to wait in Twitch's words for a message that came too soon; null when they are about something else. */
        fun secondsIn(refusal: String): Int? {
            if (!refusal.contains("slow", ignoreCase = true)) return null
            val (number, unit) = Regex("""(\d+)\s*([a-z]*)""", RegexOption.IGNORE_CASE).findAll(refusal).lastOrNull()?.destructured ?: return null
            return number.toIntOrNull()?.let { if (unit.startsWith("m", ignoreCase = true)) it * 60 else it }
        }
    }
}

/** The slow mode of the channels whose chat is open, for the countdown on the chat box's send button. */
@Singleton
class SlowModes @Inject constructor(
    private val helix: HelixClient,
    private val roles: ModRoles,
    private val session: SessionStore,
) {
    private val rooms = MutableStateFlow<Map<String, SlowMode>>(emptyMap())

    fun room(channelId: String): Flow<SlowMode> = rooms.map { it[channelId] ?: SlowMode() }.distinctUntilChanged()

    private fun change(channelId: String, to: (SlowMode) -> SlowMode) = rooms.update { it + (channelId to to(it[channelId] ?: SlowMode())) }

    /** What [channelId]'s chat tells about it, as it arrives. Asks Twitch for the mode whenever the chat (re)connects. */
    suspend fun observe(channelId: String, event: ChatEvent) {
        val me = session.account?.userId ?: return
        when (event) {
            ChatEvent.Connected -> load(channelId)
            is ChatEvent.Info -> event.slowSeconds?.let { s -> change(channelId) { it.copy(seconds = s) } }
            is ChatEvent.Message -> {
                val m = event.message
                val here = m.sourceChannelId == null || m.sourceChannelId == channelId
                if (m.userId == me && here) change(channelId) { it.seen(m, SystemClock.elapsedRealtime()) }
            }
            else -> Unit
        }
    }

    private suspend fun load(channelId: String) {
        val settings = catching { helix.getChatSettings(channelId) }.getOrNull() ?: return
        val moderates = catching { roles.canModerate(channelId) }.getOrNull() == true
        change(channelId) { it.copy(seconds = settings.slowModeSeconds?.takeIf { settings.slowMode } ?: 0, exempt = moderates || it.exempt) }
    }

    /** Another account's messages and roles say nothing about the next one's. */
    fun clear() {
        rooms.value = emptyMap()
    }

    /** The user's message went out. */
    fun sent(channelId: String) = change(channelId) { it.copy(lastSentAt = SystemClock.elapsedRealtime(), refusedUntil = null) }

    /** Twitch turned the user's message down, saying [why]. */
    fun refused(channelId: String, why: String) {
        val seconds = SlowMode.secondsIn(why) ?: return
        change(channelId) {
            it.copy(seconds = maxOf(it.seconds, seconds), exempt = false, refusedUntil = SystemClock.elapsedRealtime() + seconds * 1_000L)
        }
    }
}
