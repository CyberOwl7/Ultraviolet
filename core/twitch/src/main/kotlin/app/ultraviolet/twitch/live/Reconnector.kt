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
 * once a connection held for [STEADY_MS] after [connected]: a server that accepts the connection and closes it right
 * away is asked less and less often too. [wakeNow] cuts the current wait short. [clockMs] only ever goes forward.
 */
internal class Reconnector(private val backoffMs: LongArray, private val clockMs: () -> Long = { System.nanoTime() / 1_000_000 }) {
    private val wake = Channel<Unit>(Channel.CONFLATED)
    @Volatile private var attempt = 0
    /** When the last connection came up; null: dropped since. */
    @Volatile private var connectedAt: Long? = null

    fun wakeNow() {
        wake.trySend(Unit)
    }

    fun connected() {
        connectedAt = clockMs()
    }

    /** The connection that came up last held long enough to count as a good one. */
    private fun wasSteady(): Boolean = connectedAt?.let { clockMs() - it >= STEADY_MS } == true

    /** The wait before the next attempt, in ms; counts one more failed attempt. */
    fun nextWaitMs(): Long {
        if (wasSteady()) attempt = 0
        connectedAt = null
        return backoffMs[min(attempt++, backoffMs.lastIndex)]
    }

    /** The wait before moving to another address the server named: none, unless the last connection didn't last. */
    fun nextMoveMs(): Long {
        if (!wasSteady()) return nextWaitMs()
        attempt = 0
        connectedAt = null
        return 0
    }

    /** [nextWaitMs] in whole seconds. */
    fun nextWaitSeconds(): Int = (nextWaitMs() / 1000).toInt()

    /** Waits [ms], or until [wakeNow]; a wake from before this call (before the drop) doesn't count. */
    suspend fun pause(ms: Long) {
        while (wake.tryReceive().isSuccess) { /* dropped */ }
        if (ms > 0) withTimeoutOrNull(ms) { wake.receive() }
    }

    suspend fun pauseSeconds(seconds: Int) = pause(seconds * 1000L)

    companion object {
        const val STEADY_MS = 30_000L

        fun seconds(backoff: IntArray = LIVE_BACKOFF_SECONDS) = Reconnector(LongArray(backoff.size) { backoff[it] * 1000L })
    }
}
