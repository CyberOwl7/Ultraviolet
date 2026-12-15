package app.ultraviolet.twitch.playback

/**
 * How fast the connection is, for picking a quality, from the segments the player downloads.
 *
 * At the live edge with Twitch's low latency, a segment arrives only as fast as the broadcast produces it: 2 s of
 * video take 2 s to download however fast the connection is. Measuring throughput the usual way (bytes / download
 * time) then just returns the stream's own bitrate, and with the usual safety margin the player steps down a quality
 * on every segment until it reaches the lowest. So downloads are sorted by how long they took compared with how
 * much video they held:
 * - quicker than [PACED_FROM] x real time: a real measurement (e.g. the segments already complete when the stream
 *   starts). It also raises the [ceiling], the most the connection has been seen to manage;
 * - between that and [SLOW_FROM] x real time: paced by the broadcast. It only proves the connection is at least
 *   that fast, so it never lowers the estimate. Every [PROBE_EVERY] of these in a row the estimate creeps up by
 *   [PROBE_STEP] (up to the ceiling), so a quality dropped after a bad moment comes back;
 * - slower than real time: the connection can't keep up with this quality. A real measurement, which lowers it.
 */
class LiveBandwidth(initialBitsPerSecond: Long) {
    @Volatile var estimate: Long = initialBitsPerSecond
        private set
    private var ceiling = initialBitsPerSecond
    private var pacedInARow = 0

    /** A segment of [mediaMs] of video, [bytes] long, finished downloading in [loadMs]. */
    @Synchronized
    fun onSegmentLoaded(bytes: Long, loadMs: Long, mediaMs: Long) {
        if (bytes <= 0 || loadMs <= 0 || mediaMs <= 0) return
        val rate = bytes * 8_000 / loadMs
        val ratio = loadMs.toDouble() / mediaMs
        when {
            ratio < PACED_FROM -> {
                pacedInARow = 0
                ceiling = maxOf(ceiling, rate)
                estimate = blend(estimate, rate)
            }
            ratio <= SLOW_FROM -> {
                estimate = maxOf(estimate, rate)
                if (++pacedInARow >= PROBE_EVERY) {
                    pacedInARow = 0
                    estimate = maxOf(estimate, minOf((estimate * (1 + PROBE_STEP)).toLong(), ceiling))
                }
            }
            else -> {
                pacedInARow = 0
                estimate = blend(estimate, rate)
            }
        }
    }

    /** The most the connection has been seen to manage (kept with the estimate, see [reset]). */
    val best: Long @Synchronized get() = ceiling

    /**
     * Starts again from [estimate] with [ceiling] as the most seen (at least the estimate): another network, or what
     * this one managed before. Paced segments then climb from here as usual, up to the ceiling.
     */
    @Synchronized
    fun reset(estimate: Long, ceiling: Long = estimate) {
        if (estimate <= 0) return
        this.estimate = estimate
        this.ceiling = maxOf(ceiling, estimate)
        pacedInARow = 0
    }

    private fun blend(old: Long, sample: Long): Long = (old * (1 - WEIGHT) + sample * WEIGHT).toLong()

    companion object {
        const val PACED_FROM = 0.6
        const val SLOW_FROM = 1.15
        const val PROBE_EVERY = 10
        const val PROBE_STEP = 0.1
        /** How much a new real measurement counts against the old estimate. */
        const val WEIGHT = 0.5
    }
}
