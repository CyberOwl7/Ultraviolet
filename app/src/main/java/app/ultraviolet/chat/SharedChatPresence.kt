package app.ultraviolet.chat

import app.ultraviolet.twitch.catching
import app.ultraviolet.twitch.chat.ChatEvent
import app.ultraviolet.twitch.chat.SharedChatSession
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Whether a channel is in a Shared Chat right now. Signed in, Twitch's word counts ([ask], and its events through
 * [told]); guests ([ask] is null), and while Twitch can't be asked, go by the channels messages arrive from live
 * ([arrivedFrom]), until those have been quiet for a while. Chat from earlier says nothing about now: a message of
 * last night's Shared Chat still names its channel. Main thread only.
 */
class SharedChatPresence(private val scope: CoroutineScope, private val ask: (suspend () -> SharedChatSession?)?) {
    /** [session] by Twitch's word, else the other channels heard from lately ([sources]). */
    data class State(val session: SharedChatSession? = null, val sources: Set<String> = emptySet())

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state.asStateFlow()

    /** The last question to Twitch went unanswered. */
    private var unanswered = false
    /** Counts [told], so that an answer that was overtaken by an event is dropped. */
    private var events = 0
    private var asking: Job? = null
    private var rechecks: Job? = null
    private val heard = HashSet<String>()
    private var listening: Job? = null

    /** Twitch said what the session is now (null: none). */
    fun told(session: SharedChatSession?) {
        events++
        set(session)
    }

    /** Asks Twitch again: on opening the channel, and after a reconnect (an end in between was never told). */
    suspend fun check() {
        val ask = ask ?: return
        val before = events
        val answer = catching { ask() }
        unanswered = answer.isFailure
        if (answer.isSuccess && before == events) set(answer.getOrNull())
    }

    /** A message from [channelId], another channel, has just arrived (not one from the history). */
    fun arrivedFrom(channelId: String) {
        if (_state.value.session?.participantIds?.contains(channelId) == true) return
        if (ask == null || unanswered) hear(channelId)
        // Twitch never told of this one (or it has ended and this is a straggler): ask, at most once a minute.
        if (ask != null && asking?.isActive != true) {
            asking = scope.launch {
                check()
                if (unanswered) hear(channelId)
                delay(ASK_MS)
            }
        }
    }

    private fun hear(channelId: String) {
        if (_state.value.session != null) return
        heard += channelId
        if (channelId !in _state.value.sources) _state.value = State(sources = _state.value.sources + channelId)
        if (listening?.isActive == true) return
        listening = scope.launch {
            while (_state.value.sources.isNotEmpty()) {
                heard.clear()
                delay(QUIET_MS)
                _state.value = State(sources = heard.toSet())
            }
        }
    }

    private fun set(session: SharedChatSession?) {
        // One channel left isn't a shared chat any more.
        val now = session?.takeIf { it.participants.size > 1 }
        listening?.cancel()
        _state.value = State(now)
        if (now == null) {
            // Last: this may be running in it.
            rechecks?.cancel()
        } else if (rechecks?.isActive != true) {
            // In case its end is never told (a refused subscription).
            rechecks = scope.launch {
                while (true) {
                    delay(RECHECK_MS)
                    check()
                }
            }
        }
    }

    companion object {
        const val ASK_MS = 60_000L
        const val RECHECK_MS = 5 * 60_000L
        /** A channel nobody wrote in for this long (up to twice as long) counts as gone. */
        const val QUIET_MS = 5 * 60_000L

        /** The other channel of a Shared Chat that [event] came from, if any. Gaps filled in later don't count. */
        fun sourceOf(event: ChatEvent): String? = when (event) {
            is ChatEvent.Message -> event.message.sourceChannelId?.takeIf { it != event.message.channelId }
            is ChatEvent.Notice -> event.info.sourceChannelId?.takeIf { it != event.info.channelId }
            else -> null
        }?.ifBlank { null }
    }
}
