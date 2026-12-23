package app.ultraviolet.twitch.chat

import app.ultraviolet.twitch.catching
import app.ultraviolet.twitch.orElse
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.launch

/**
 * Fills the hole a dropped connection leaves in chat: after a [ChatEvent.Reconnecting], the next
 * [ChatEvent.Connected] fetches recent chat with [fetch] (e.g. [RecentMessages]) and emits it as one
 * [ChatEvent.Backfill]. Live events keep flowing meanwhile; the receiver dedupes by message ID. A failed fetch
 * is skipped quietly (the gap stays, the chat goes on). [resumed]: this chat was read before and left for a while, so
 * the first [ChatEvent.Connected] has a hole before it too.
 */
fun Flow<ChatEvent>.fillGaps(resumed: Boolean = false, fetch: suspend () -> List<ChatEvent>): Flow<ChatEvent> = channelFlow {
    var dropped = resumed
    collect { event ->
        send(event)
        when (event) {
            is ChatEvent.Reconnecting -> dropped = true
            ChatEvent.Connected -> if (dropped) {
                dropped = false
                launch {
                    val missed = catching {
                        fetch()
                    }.orElse { _ ->
                        emptyList()
                    }
                    if (missed.isNotEmpty()) send(ChatEvent.Backfill(missed))
                }
            }
            else -> Unit
        }
    }
}
