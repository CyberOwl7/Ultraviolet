package app.ultraviolet.playback

/** Where stuttering video most likely comes from, as far as the player can tell (see [FrameDrops]). */
enum class FrameDropSource {
    /** Downloads too slow for the stream, or stalls with the buffer run dry: the phone's own connection. */
    Connection,
    /** Downloads are quick, but Twitch hands out the newest segments late and unevenly. */
    Twitch,
    /** The stream itself has fewer frames than it says (the broadcaster's encoder or upload drops them). */
    Broadcaster,
    /** Everything arrives in time, but this phone decodes or shows frames too late. */
    Device,
}

/** A verdict with the numbers behind it (for the stats panel). */
data class FrameDropVerdict(
    val source: FrameDropSource,
    /** Frames per second in the stream itself (content time), when measured. */
    val streamFps: Float? = null,
    /** Median download time per second of video (0.5 = half its play time). */
    val loadRatio: Float? = null,
    /** How unevenly the newest segments arrive: the spread of their lateness, ms. */
    val arrivalSpreadMs: Long? = null,
    /** Frames this phone dropped in the window, per 100 shown. */
    val devicePercent: Float? = null,
)

/**
 * Tells where dropped or missing frames come from, from what the player sees over the last [WINDOW_MS]:
 * - the decoder's counters (frames that came in the stream, and those this phone dropped for being late),
 *   against the stream's time that passed, so catch-up speed doesn't count: fewer frames per second of
 *   stream than the stream announces means they are missing at the source;
 * - how long each segment took to download against how long it plays (the connection);
 * - how late the newest segments arrive after Twitch's time for them, and how unevenly (Twitch's delivery);
 * - stalls with the buffer run dry.
 *
 * A heuristic, never checked on a device against known causes: the order of the checks is the most likely cause
 * first (a slow connection also makes segments late, a struggling phone also drops frames). Not thread-safe: fed
 * and read on the player's thread.
 */
class FrameDrops(private val now: () -> Long = System::currentTimeMillis) {
    private data class Segment(val atMs: Long, val loadRatio: Float, val arrivalLagMs: Long?)
    private data class Frames(val atMs: Long, val inStream: Long, val dropped: Long, val contentMs: Long)

    private val segments = ArrayDeque<Segment>()
    private val frames = ArrayDeque<Frames>()
    private val stalls = ArrayDeque<Long>()
    private var lastCounters: Triple<Long, Long, Long>? = null // in stream, dropped, content position

    fun reset() {
        segments.clear(); frames.clear(); stalls.clear(); lastCounters = null
    }

    /** A media segment of [mediaMs] downloaded in [loadMs]; [arrivalLagMs]: how late after its program time. */
    fun onSegment(loadMs: Long, mediaMs: Long, arrivalLagMs: Long?) {
        if (mediaMs <= 0 || loadMs < 0) return
        segments += Segment(now(), loadMs.toFloat() / mediaMs, arrivalLagMs)
        trim()
    }

    fun onStall() {
        stalls += now()
        trim()
    }

    /**
     * The decoder's running totals: frames that came in the stream ([inStream]: shown + dropped + skipped), those
     * dropped for being late, and the stream position ([positionMs]). Samples across a seek or a jump are skipped.
     */
    fun onCounters(inStream: Long, dropped: Long, positionMs: Long) {
        val last = lastCounters
        lastCounters = Triple(inStream, dropped, positionMs)
        if (last == null) return
        val dFrames = inStream - last.first
        val dDropped = dropped - last.second
        val dContent = positionMs - last.third
        // A seek, a reload (counters start over) or a skip: not a measurement.
        if (dFrames < 0 || dDropped < 0 || dContent <= 0 || dContent > MAX_SAMPLE_MS) return
        frames += Frames(now(), dFrames, dDropped, dContent)
        trim()
    }

    /** The picture isn't decoded while nobody sees it (UnseenPicture): its frames aren't missing, and what was counted is over. */
    fun onUnseen() {
        frames.clear()
        lastCounters = null
    }

    /** The verdict for the window, or null while nothing looks wrong (or too little is known). [announcedFps]: the quality's. */
    fun verdict(announcedFps: Float?, bandwidth: Long?, bitrate: Long?): FrameDropVerdict? {
        trim()
        return classify(
            streamFps = streamFps(),
            announcedFps = announcedFps,
            devicePercent = devicePercent(),
            loadRatio = median(segments.map { it.loadRatio }),
            arrivalSpreadMs = arrivalSpread(),
            stalls = stalls.size,
            bandwidth = bandwidth,
            bitrate = bitrate,
        )
    }

    private fun streamFps(): Float? {
        val ms = frames.sumOf { it.contentMs }
        if (ms < MIN_MEASURED_MS) return null
        return frames.sumOf { it.inStream } * 1000f / ms
    }

    private fun devicePercent(): Float? {
        val total = frames.sumOf { it.inStream }
        if (total <= 0) return null
        return frames.sumOf { it.dropped } * 100f / total
    }

    private fun arrivalSpread(): Long? {
        val lags = segments.mapNotNull { it.arrivalLagMs }.sorted()
        if (lags.size < MIN_SEGMENTS) return null
        return lags[lags.size * 9 / 10] - lags.first()
    }

    private fun trim() {
        val since = now() - WINDOW_MS
        while (segments.firstOrNull()?.let { it.atMs < since } == true) segments.removeFirst()
        while (frames.firstOrNull()?.let { it.atMs < since } == true) frames.removeFirst()
        while (stalls.firstOrNull()?.let { it < since } == true) stalls.removeFirst()
    }

    companion object {
        const val WINDOW_MS = 30_000L
        private const val MAX_SAMPLE_MS = 5_000L
        private const val MIN_MEASURED_MS = 5_000L
        private const val MIN_SEGMENTS = 4

        /** Below this share of the announced frame rate, frames are missing in the stream itself. */
        const val MISSING_FRAMES_RATIO = 0.85f
        /** Downloads taking more than this share of their play time: the connection is at its limit. */
        const val SLOW_LOAD_RATIO = 0.75f
        /** Downloads quicker than this: the connection has room to spare. */
        const val FAST_LOAD_RATIO = 0.5f
        /** Segments arriving this unevenly (ms) while downloads are quick: Twitch's delivery. */
        const val LATE_SPREAD_MS = 2_500L
        /** More than this many frames dropped per 100 by the phone itself. */
        const val DEVICE_PERCENT = 1f

        /** The verdict from the window's numbers; null when nothing is wrong. Pure. */
        fun classify(
            streamFps: Float?,
            announcedFps: Float?,
            devicePercent: Float?,
            loadRatio: Float?,
            arrivalSpreadMs: Long?,
            stalls: Int,
            bandwidth: Long?,
            bitrate: Long?,
        ): FrameDropVerdict? {
            val missing = streamFps != null && announcedFps != null && announcedFps > 0 && streamFps < announcedFps * MISSING_FRAMES_RATIO
            val deviceDrops = devicePercent != null && devicePercent > DEVICE_PERCENT
            val late = arrivalSpreadMs != null && arrivalSpreadMs > LATE_SPREAD_MS
            if (!missing && !deviceDrops && !late && stalls == 0) return null
            fun verdict(source: FrameDropSource) = FrameDropVerdict(source, streamFps, loadRatio, arrivalSpreadMs, devicePercent)
            val slowLoads = loadRatio != null && loadRatio > SLOW_LOAD_RATIO
            val thinPipe = bandwidth != null && bitrate != null && bitrate > 0 && bandwidth < bitrate * 1.2
            val fastLoads = loadRatio != null && loadRatio < FAST_LOAD_RATIO
            return when {
                slowLoads || (stalls > 0 && thinPipe) -> verdict(FrameDropSource.Connection)
                missing && !deviceDrops -> verdict(FrameDropSource.Broadcaster)
                fastLoads && (late || stalls > 0) -> verdict(FrameDropSource.Twitch)
                deviceDrops -> verdict(FrameDropSource.Device)
                missing -> verdict(FrameDropSource.Broadcaster)
                stalls > 0 || late -> if (loadRatio == null) null else verdict(FrameDropSource.Connection)
                else -> null
            }
        }

        private fun median(values: List<Float>): Float? = values.sorted().takeIf { it.isNotEmpty() }?.let { it[it.size / 2] }
    }
}
