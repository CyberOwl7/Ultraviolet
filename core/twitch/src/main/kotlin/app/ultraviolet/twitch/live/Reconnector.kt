package app.ultraviolet.twitch.live

import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.min

/** A connection the app keeps open, told when the phone's network goes away and comes back. */
interface LiveConnection {
    /** The network came back: skip the rest of the backoff and reconnect now (nothing happens while connected). */
    fun reconnectNow()

    /** The network went away: drop the socket at once instead of waiting for it to time out. */
    fun connectionLost()
}

/**
 * The waits of a connection loop between attempts: [backoffMs] in turn (the last one repeated), from the start again
 * once [connected]. [wakeNow] cuts the current wait short.
 */
internal class Reconnector(private val backoffMs: LongArray) {
    private val wake = Channel<Unit>(Channel.CONFLATED)
    @Volatile private var attempt = 0

    fun wakeNow() {
        wake.trySend(Unit)
    }

    fun connected() {
        attempt = 0
    }

    /** The wait before the next attempt, in ms; counts one more failed attempt. */
    fun nextWaitMs(): Long = backoffMs[min(attempt++, backoffMs.lastIndex)]

    /** [nextWaitMs] in whole seconds. */
    fun nextWaitSeconds(): Int = (nextWaitMs() / 1000).toInt()

    /** Waits [ms], or until [wakeNow]; a wake from before this call (before the drop) doesn't count. */
    suspend fun pause(ms: Long) {
        while (wake.tryReceive().isSuccess) Unit
        if (ms > 0) withTimeoutOrNull(ms) { wake.receive() }
    }

    suspend fun pauseSeconds(seconds: Int) = pause(seconds * 1000L)

    companion object {
        fun seconds(backoff: IntArray = LIVE_BACKOFF_SECONDS) = Reconnector(LongArray(backoff.size) { backoff[it] * 1000L })
    }
}
