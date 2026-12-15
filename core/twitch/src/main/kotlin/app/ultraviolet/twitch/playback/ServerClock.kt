package app.ultraviolet.twitch.playback

import kotlin.math.abs

/**
 * How far this device's wall clock is off from Twitch's servers.
 *
 * The player measures latency as "device clock minus the segment's PROGRAM-DATE-TIME", so a phone clock that runs a
 * few seconds fast looks like extra latency (and the player would try to catch up with something that isn't there).
 *
 * Each server timestamp only says the server's clock read T at some moment between sending the request and getting
 * the answer, so it bounds the offset to an interval. Intersecting the intervals of many responses narrows the
 * offset down to about the shortest round trip seen. Samples: Twitch's `SERVER-TIME` in master playlists (10 ms
 * resolution) and HTTP `Date` headers (1 s resolution).
 *
 * [monotonicMs] is a clock that doesn't jump when the user or the network changes the wall clock
 * (SystemClock.elapsedRealtime on Android); a wall-clock change is detected with it and discards older samples.
 */
class ServerClock(
    private val wallMs: () -> Long = System::currentTimeMillis,
    private val monotonicMs: () -> Long = { System.nanoTime() / 1_000_000 },
) {
    // Bounds on (server time - device time), in ms.
    private var low = Long.MIN_VALUE
    private var high = Long.MAX_VALUE
    private var wallMinusMonotonic: Long? = null

    @Volatile private var ahead: Long? = null

    /**
     * How many ms the device clock is ahead of Twitch (negative: behind), or null while unknown. Offsets smaller
     * than [IGNORE_BELOW_MS] read as 0: not worth correcting.
     */
    val deviceAheadMs: Long? get() = ahead

    /**
     * The server said its clock read [serverMs] (accurate to [resolutionMs]: the true value is in
     * [serverMs, serverMs + resolutionMs)) at some moment between [sentAtMs] and [receivedAtMs] (device wall clock).
     */
    @Synchronized
    fun onSample(serverMs: Long, resolutionMs: Long, sentAtMs: Long, receivedAtMs: Long) {
        if (receivedAtMs < sentAtMs || receivedAtMs - sentAtMs > MAX_ROUND_TRIP_MS) return
        val base = wallMs() - monotonicMs()
        val previousBase = wallMinusMonotonic
        if (previousBase == null || abs(base - previousBase) > CLOCK_JUMP_MS) {
            low = Long.MIN_VALUE
            high = Long.MAX_VALUE
            ahead = null
        }
        wallMinusMonotonic = base
        val sampleLow = serverMs - receivedAtMs
        val sampleHigh = serverMs + resolutionMs - sentAtMs
        val newLow = maxOf(low, sampleLow)
        val newHigh = minOf(high, sampleHigh)
        if (newLow > newHigh) {
            // Doesn't fit the earlier samples (the clocks drifted apart over a long session): start over.
            low = sampleLow
            high = sampleHigh
        } else {
            low = newLow
            high = newHigh
        }
        if (high - low > MAX_UNCERTAINTY_MS) return
        val offset = -(low + (high - low) / 2)
        ahead = if (abs(offset) < IGNORE_BELOW_MS) 0L else offset
    }

    @Synchronized
    fun reset() {
        low = Long.MIN_VALUE
        high = Long.MAX_VALUE
        wallMinusMonotonic = null
        ahead = null
    }

    companion object {
        /** Corrections below this aren't applied (normal jitter of the estimate). */
        const val IGNORE_BELOW_MS = 200L
        /** Only trust the estimate once it's this narrow. */
        const val MAX_UNCERTAINTY_MS = 1_500L
        /** Answers that took longer than this say too little to be worth a sample. */
        const val MAX_ROUND_TRIP_MS = 5_000L
        const val CLOCK_JUMP_MS = 1_000L

        private val SERVER_TIME = Regex("""SERVER-TIME="?([0-9]+(?:\.[0-9]+)?)""")

        /** Twitch's `#EXT-X-TWITCH-INFO:...,SERVER-TIME="1732400000.12",...` from a master playlist, in ms. */
        fun twitchServerTimeMs(masterPlaylist: String): Long? {
            val info = masterPlaylist.lineSequence().firstOrNull { it.startsWith("#EXT-X-TWITCH-INFO:") } ?: return null
            val seconds = SERVER_TIME.find(info)?.groupValues?.get(1)?.toBigDecimalOrNull() ?: return null
            return seconds.movePointRight(3).toLong()
        }
    }
}
