package app.ultraviolet.chat

import app.ultraviolet.twitch.chat.ChatEvent
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.update
import javax.inject.Inject
import javax.inject.Singleton

/**
 * How long each channel's chat has to wait for its video (see ChatDelay): told by whoever plays the stream (the
 * playback service, the multi-view's tiles), read by the chats (see [HeldChat]).
 */
@Singleton
class ChatDelays @Inject constructor(private val display: ChatDisplaySettings) {
    private val behind = MutableStateFlow<Map<String, Long>>(emptyMap())
    /** Channels whose chat is wanted right away this time, until their video has caught up. */
    private val shownNow = MutableStateFlow<Set<String>>(emptySet())

    /** [login]'s video is later than usual by [ms]; 0: it isn't, or nothing plays. */
    fun set(login: String, ms: Long) {
        val key = login.lowercase()
        behind.update { if (ms > 0) it + (key to ms) else it - key }
        if (ms <= 0) shownNow.update { it - key }
    }

    /** "Show now": [login]'s chat stops waiting until the next time its video falls behind. */
    fun showNow(login: String) = shownNow.update { it + login.lowercase() }

    /** How long (ms) [login]'s chat waits, by Settings › Chat. */
    fun waitFor(login: String): Flow<Long> {
        val key = login.lowercase()
        return combine(behind, shownNow, display.prefs) { ms, now, prefs ->
            if (!prefs.keepInStep || key in now) 0L else ms[key] ?: 0L
        }.distinctUntilChanged()
    }
}

/**
 * Chat events waiting for the video, oldest first. Each is due once the wait of that moment has passed since it came:
 * a video that falls further behind stops the chat for as long, one that catches up lets it go. Main thread only.
 */
class HeldChat<T : Any>(private val max: Int = MAX) {
    private val waiting = ArrayDeque<Pair<Long, T>>()

    val isEmpty: Boolean get() = waiting.isEmpty()

    /** Keeps [event], which came at [now]. False if it needn't wait: nothing before it does, and [waitMs] is 0. */
    fun hold(event: T, now: Long, waitMs: Long): Boolean {
        if (waitMs <= 0 && waiting.isEmpty()) return false
        waiting.addLast(now to event)
        return true
    }

    /** Takes the next event that is due at [now], if any. */
    fun due(now: Long, waitMs: Long): T? {
        val (cameAt, _) = waiting.firstOrNull() ?: return null
        return if (now - cameAt >= waitMs || waiting.size > max) waiting.removeFirst().second else null
    }

    private companion object {
        /** A chat this busy isn't kept waiting any longer: the oldest go. */
        const val MAX = 3_000
    }
}

/**
 * Whether this tells what happened in the stream and so waits for the video: not the state of the connection and the
 * chat's own notes, nor what the user ([me]) wrote.
 */
fun ChatEvent.waitsForVideo(me: String?): Boolean = when (this) {
    is ChatEvent.Message -> me == null || message.userId != me
    is ChatEvent.Notice -> me == null || info.userId != me
    ChatEvent.Connected, is ChatEvent.Problem, is ChatEvent.Info, is ChatEvent.Reconnecting, is ChatEvent.SharedChatChanged -> false
    is ChatEvent.MessageDeleted, is ChatEvent.MessageFlags, is ChatEvent.UserCleared, ChatEvent.ChatCleared,
    is ChatEvent.Backfill, is ChatEvent.ChannelActivity,
    -> true
}
