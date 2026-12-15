package app.ultraviolet.twitch.playback

import java.time.Instant
import java.util.TreeMap

/**
 * How far the program times Media3 gives a live stream's media are off from the program times Twitch wrote on
 * each segment (EXT-X-PROGRAM-DATE-TIME), fed with every media playlist the player gets.
 *
 * Media3 reads only a playlist's first program time and times the rest by adding segment durations; within one
 * discontinuity its samples simply follow on. When the streamer's connection drops and comes back, Twitch's program
 * times jump ahead by the outage while the media doesn't, so Media3's "live offset" keeps the outage in it (it is
 * measured from the first program time the player saw): the latency shows several seconds or more too high and the
 * catch-up chases a target it can never reach. [driftAt] is that difference (Twitch's time minus Media3's) for the
 * media at a given Media3 time: subtract it from the measured latency.
 *
 * Model: a segment that starts a discontinuity Media3 hasn't seen gets the time Media3 gives it in the playlist it
 * first appears in (that playlist's first program time + the durations before it); the next ones follow on by
 * duration. [reset] when the player starts a new timeline (a new master playlist).
 */
class ProgramTimeDrift(private val keep: Int = 300) {
    private class Known(val sequence: Long, val media3StartMs: Long, val durationMs: Long)

    private var last: Known? = null
    /** Media3 start time → drift there. */
    private val drifts = TreeMap<Long, Long>()
    /** Segment URI → Twitch's program time of its end (for the arrival of a loaded segment). */
    private val ends = LinkedHashMap<String, Long>()

    /** The drift of the newest segment (0 until a playlist with program times came). */
    @get:Synchronized
    var latestMs: Long = 0L
        private set

    /** (When a playlist came, how old its newest program-timed segment's end was then), real-time ms. */
    private val ages = ArrayDeque<Pair<Long, Long>>()

    /**
     * How far Twitch's program times run behind real time, beyond the usual delay of a fresh playlist (0 when they
     * don't, or before there are [MIN_AGES] playlists). After a streamer's connection drops packets or comes back,
     * Twitch can keep stamping the stream with the broadcaster's own clock, which then lags by the time lost: debug
     * reports read 32 s latency (jumping to live didn't change it) while the stream played ~1-2 s behind. Media3's
     * live offset and the arrivals timed by these stamps carry that lag; it is taken out of both. Measured from the
     * freshest playlist of the last [AGE_WINDOW_MS] (a slow playlist load only makes one look older).
     */
    @get:Synchronized
    var behindMs: Long = 0L
        private set

    @Synchronized
    fun reset() {
        last = null
        drifts.clear()
        ends.clear()
        latestMs = 0L
        ages.clear()
        behindMs = 0L
    }

    /**
     * A media playlist as the player gets it (after ad filtering). [nowMs]: the real time (Twitch's clock) it came,
     * for [behindMs]; null: not measured.
     */
    @Synchronized
    fun onPlaylist(playlist: String, nowMs: Long? = null) {
        val segments = parse(playlist)
        if (nowMs != null) noteAge(segments, nowMs)
        // Media3's start of this playlist: its first program time minus the durations before that segment.
        val anchor = segments.firstOrNull { it.programMs != null } ?: return
        val playlistStartMs = anchor.programMs!! - anchor.relativeMs
        var realMs: Long? = null
        for (s in segments) {
            val real = s.programMs ?: realMs ?: continue
            realMs = real + s.durationMs
            s.uri?.let { ends[it] = real + s.durationMs }
            // A segment without its own time (a guessed low-latency one): counted when it comes with one.
            if (s.programMs == null) continue
            val prev = last
            if (prev != null && s.sequence <= prev.sequence) continue
            val media3 = if (prev != null && !s.startsDiscontinuity && s.sequence == prev.sequence + 1) {
                prev.media3StartMs + prev.durationMs
            } else {
                playlistStartMs + s.relativeMs
            }
            val known = Known(s.sequence, media3, s.durationMs)
            last = known
            drifts[media3] = real - media3
            latestMs = real - media3
        }
        while (drifts.size > keep) drifts.pollFirstEntry()
        val extra = ends.size - keep
        if (extra > 0) ends.keys.iterator().let { repeat(extra) { _ -> it.next(); it.remove() } }
    }

    private fun noteAge(segments: List<Segment>, nowMs: Long) {
        // The newest segment Twitch timed itself (guessed low-latency ones have no time of their own).
        val newest = segments.lastOrNull { it.programMs != null } ?: return
        ages.addLast(nowMs to nowMs - (newest.programMs!! + newest.durationMs))
        while (ages.isNotEmpty() && nowMs - ages.first().first > AGE_WINDOW_MS) ages.removeFirst()
        if (ages.size < MIN_AGES) return
        val freshest = ages.minOf { it.second }
        behindMs = if (freshest > BEHIND_THRESHOLD_MS) freshest - USUAL_AGE_MS else 0L
    }

    /** The drift for media Media3 places at [media3Ms] (a program time in Media3's terms). */
    @Synchronized
    fun driftAt(media3Ms: Long): Long = drifts.floorEntry(media3Ms)?.value ?: drifts.firstEntry()?.value ?: latestMs

    /** Twitch's program time of the end of the segment at [uri], if it was in a playlist. */
    @Synchronized
    fun endOf(uri: String): Long? = ends[uri]

    internal data class Segment(
        val sequence: Long,
        /** An EXT-X-DISCONTINUITY right before it (a new segment is at the tail, so its tag is always still there). */
        val startsDiscontinuity: Boolean,
        val relativeMs: Long,
        val durationMs: Long,
        val programMs: Long?,
        val uri: String?,
    )

    internal companion object {
        private const val AGE_WINDOW_MS = 20_000L
        private const val MIN_AGES = 3
        /** A fresh playlist's newest segment ended about this long ago (transcoding, delivery). */
        private const val USUAL_AGE_MS = 1_000L
        /** Fresher than this: the program times are taken as they are. */
        private const val BEHIND_THRESHOLD_MS = 5_000L

        fun parse(playlist: String): List<Segment> {
            val out = ArrayList<Segment>()
            var sequence = 0L
            var discontinuity = false
            var relativeMs = 0L
            var durationMs: Long? = null
            var programMs: Long? = null
            for (raw in playlist.lineSequence()) {
                val line = raw.trim()
                when {
                    line.startsWith("#EXT-X-MEDIA-SEQUENCE:") -> sequence = line.substringAfter(':').trim().toLongOrNull() ?: 0L
                    line == "#EXT-X-DISCONTINUITY" -> discontinuity = true
                    line.startsWith("#EXT-X-PROGRAM-DATE-TIME:") ->
                        programMs = runCatching { Instant.parse(line.substringAfter(':').trim()).toEpochMilli() }.getOrNull()
                    line.startsWith("#EXTINF:") ->
                        durationMs = line.substringAfter(':').substringBefore(',').trim().toDoubleOrNull()?.let { (it * 1000).toLong() }
                    line.isNotEmpty() && !line.startsWith("#") -> {
                        val d = durationMs ?: continue
                        out += Segment(sequence, discontinuity, relativeMs, d, programMs, line)
                        relativeMs += d
                        sequence++
                        durationMs = null
                        programMs = null
                        discontinuity = false
                    }
                }
            }
            return out
        }
    }
}
