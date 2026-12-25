package app.ultraviolet.streaks

import java.util.concurrent.ConcurrentHashMap

/**
 * Streams whose background lurk failed, and until when each is left alone. One whose streak is still to keep is tried
 * again soon, after growing pauses ([STREAK_PAUSES_MS]): a short stream could be over otherwise, and one that stays
 * broken doesn't drain the battery. Any other waits [PAUSE_MS].
 */
class FailedStreams {
    /** [tries]: how many times in a row it failed with its streak still to keep. */
    private data class Failure(val tries: Int, val until: Long)

    private val failures = ConcurrentHashMap<String, Failure>()

    /** Streams not to lurk at [now]. */
    fun paused(now: Long): Set<String> {
        // Kept for a while after the pause: the next failure's pause depends on the ones before.
        failures.entries.removeIf { it.value.until + FORGET_AFTER_MS < now }
        return failures.filterValues { it.until > now }.keys.toSet()
    }

    /** [streamId] failed at [now]: how long it is left alone. */
    fun failed(streamId: String, streakToKeep: Boolean, now: Long): Long {
        val before = tries(streamId)
        val pause = if (streakToKeep) STREAK_PAUSES_MS[before.coerceAtMost(STREAK_PAUSES_MS.lastIndex)] else PAUSE_MS
        failures[streamId] = Failure(if (streakToKeep) before + 1 else before, now + pause)
        return pause
    }

    fun tries(streamId: String): Int = failures[streamId]?.tries ?: 0

    /** [streamId]'s pause is over at [now], after [tries] failures; they were forgotten if the app was restarted meanwhile. */
    fun restore(streamId: String, tries: Int, now: Long) {
        failures.putIfAbsent(streamId, Failure(tries, now))
    }

    /** [streamId] played long enough: its next failure is a first one. */
    fun forget(streamId: String) {
        failures.remove(streamId)
    }

    companion object {
        const val PAUSE_MS = 30 * 60_000L
        /** The pause after each failure in a row while the streak is still to keep; the last one repeats. */
        val STREAK_PAUSES_MS = listOf(5 * 60_000L, 10 * 60_000L, 30 * 60_000L)
        private const val FORGET_AFTER_MS = 2 * 60 * 60_000L
    }
}
