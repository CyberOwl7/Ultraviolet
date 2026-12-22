package app.ultraviolet.streaks

/**
 * What a background lurk does about playback errors, asked once per tick while its player stands in an error. The
 * first error is retried in place at once, the next ones with a freshly resolved stream after growing pauses
 * ([PAUSES_MS]). A lost connection is waited out and counts for nothing; so is an error once the lurk played on for
 * [STABLE_MS]. Only errors in a row while online end the lurk.
 */
class LurkRetry {
    enum class Step {
        /** Nothing now: no network, or the pause before the next try. */
        Wait,
        /** Prepare the player again, from the live edge. */
        Prepare,
        /** Get the stream anew (its playlist's token may have run out) and play that. */
        Reload,
        GiveUp,
    }

    private var errors = 0
    private var waitedMs = 0L
    private var playedMs = 0L

    /** The lurk was without a network at some point: that it didn't play long enough isn't the stream's fault. */
    var wasOffline = false
        private set

    /** The player stands in an error, [tickMs] after the last look. */
    fun onError(online: Boolean, tickMs: Long): Step {
        playedMs = 0L
        if (!online) {
            wasOffline = true
            return Step.Wait
        }
        if (errors >= PAUSES_MS.size) return Step.GiveUp
        if (waitedMs < PAUSES_MS[errors]) {
            waitedMs += tickMs
            return Step.Wait
        }
        errors++
        waitedMs = 0L
        return if (errors == 1) Step.Prepare else Step.Reload
    }

    /** No error, but the picture isn't moving. */
    fun onStalled(online: Boolean) {
        if (!online) wasOffline = true
    }

    /** The picture moved for another [tickMs]. */
    fun onPlayed(tickMs: Long) {
        playedMs += tickMs
        if (playedMs >= STABLE_MS) {
            errors = 0
            waitedMs = 0L
        }
    }

    companion object {
        /** The pause before each try in a row; after the last one fails the lurk gives up (about two minutes in all). */
        val PAUSES_MS = listOf(0L, 5_000L, 15_000L, 30_000L, 60_000L)

        /** Played this long since the last error, the next one starts over. */
        const val STABLE_MS = 60_000L
    }
}
