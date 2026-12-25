package app.ultraviolet.streaks

/** The streams left alone for a while after the user stopped their lurk, stored as "streamId:until" (pure, unit-tested). */
internal object RestingStreams {
    private fun until(entry: String): Long = entry.substringAfter(':', "").toLongOrNull() ?: 0L

    /** The IDs of those in [stored] still resting at [now]. */
    fun now(stored: Set<String>, now: Long): Set<String> = stored.filter { until(it) > now }.map { it.substringBefore(':') }.toSet()

    /** [stored] with [streamId] resting until [until]; those done resting at [now] are dropped. */
    fun add(stored: Set<String>, streamId: String, until: Long, now: Long): Set<String> =
        stored.filter { until(it) > now && it.substringBefore(':') != streamId }.toSet() + "$streamId:$until"
}
