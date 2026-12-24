package app.ultraviolet.twitch.playback

import java.time.Instant
import java.time.OffsetDateTime
import kotlin.math.roundToLong
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** What [AdFilter.scan] found in one media playlist. */
data class AdScan(
    val adSegments: Int,
    val liveSegments: Int,
    /** When the current ad break should end, if Twitch said so (from the ad's DATERANGE). */
    val adBreakEndsAt: Instant?,
    /** "PREROLL" or "MIDROLL" when Twitch said so. */
    val rollType: String?,
    /** Twitch announced stitched ads (also just before the first ad segment shows up). */
    val adSignalled: Boolean = false,
    /** An ad is still to come, or playing, at the end of the playlist (see [AdFilter.adUpcomingOrOngoing]). */
    val adAhead: Boolean = false,
    /** How many live segments follow the last ad (all of them when there is none). */
    val liveTail: Int = 0,
) {
    val isAdBreak: Boolean get() = adSegments > 0

    /**
     * The stream itself is back at the playlist's end. Twitch keeps the ads it is done with at the front of the
     * playlist for another 14 to 38 s while live segments queue up behind them: ads *in* the playlist don't mean an
     * ad break is on. Two live segments, so that the one before the next ad of a pod doesn't count as the end.
     */
    val backToLive: Boolean get() = liveSegments > 0 && !adAhead && (adSegments == 0 || liveTail >= LIVE_AGAIN_SEGMENTS)

    private companion object {
        const val LIVE_AGAIN_SEGMENTS = 2
    }
}

/**
 * A live (non-ad) segment of a media playlist. [liveNumber]: its number in the broadcast
 * (`#EXT-X-TWITCH-LIVE-SEQUENCE`), the same in every copy of the stream, unlike [startMs] (its
 * `#EXT-X-PROGRAM-DATE-TIME`), which may differ by up to 1.6 s between two copies once one had an ad break.
 */
data class LiveSegment(
    val uri: String,
    val durationSeconds: Double,
    val startMs: Long?,
    val liveNumber: Long? = null,
    /** The `#EXT-X-MAP` line that applies to it (fMP4 streams), its URI absolute. */
    val map: String? = null,
    /** A `#EXT-X-DISCONTINUITY` right before it. */
    val discontinuity: Boolean = false,
) {
    val durationMs: Long get() = (durationSeconds * 1_000).roundToLong()
}

/**
 * The live segments of a copy of the stream ([source]: which one), and at its end the ones still being made
 * ([prefetch], Twitch's low-latency lines). [ads]: it ends in ads itself, so nothing more comes for now.
 * [recording]: not a live copy but the stream's recording (RecordingStreams), which is always some way behind.
 * [endSeconds]: how long the broadcast had run at its end, where Twitch says so.
 */
data class CopyWindow(
    val source: String,
    val segments: List<LiveSegment>,
    val prefetch: List<String> = emptyList(),
    val ads: Boolean = false,
    val recording: Boolean = false,
    val endSeconds: Double? = null,
)

/**
 * Finds the ads Twitch stitches into a live stream's HLS media playlist. (AdSplicer takes them out.)
 *
 * Twitch marks ad segments in two ways, both checked: an `#EXTINF` title other than "live" (ads are titled
 * "Amazon|…"; an empty title among "live" ones counts too), and `#EXT-X-DATERANGE` entries of class
 * "twitch-stitched-ad" covering the segment's `#EXT-X-PROGRAM-DATE-TIME` (only ranges with an end: see AdRange).
 */
object AdFilter {
    fun scan(playlist: String, now: Instant = Instant.now()): AdScan =
        if (EXTINF !in playlist) AdScan(0, 0, null, null) else scan(parse(playlist), playlist, now)

    internal fun scan(parsed: Parsed, playlist: String, now: Instant): AdScan {
        val ads = parsed.ads.count { it }
        return AdScan(
            adSegments = ads,
            liveSegments = parsed.ads.size - ads,
            adBreakEndsAt = parsed.adRanges.mapNotNull { it.end }.maxOrNull()?.takeIf { it.isAfter(now) || ads > 0 },
            rollType = parsed.adRanges.firstNotNullOfOrNull { it.rollType } ?: ROLL_TYPE.find(playlist)?.groupValues?.get(1)?.uppercase(),
            // "stitched" is what TwitchAdSolutions looks for: it appears in the ad DATERANGEs and segment titles.
            adSignalled = ads > 0 || AD_SIGNIFIER in playlist,
            adAhead = parsed.adAhead,
            liveTail = parsed.ads.size - 1 - parsed.ads.lastIndexOf(true),
        )
    }

    /**
     * Whether a stitched ad is still coming or playing at the end of [playlist]: an ad-titled segment, or an ad
     * DATERANGE that ends after the last segment does. A DATERANGE of a break that is over (it stays in the
     * playlist for a while) doesn't count.
     */
    fun adUpcomingOrOngoing(playlist: String): Boolean = AD_SIGNIFIER in playlist && parse(playlist).adAhead

    /** The live segments of a media playlist and the ones being made after them (relative URIs resolved against [baseUrl]). */
    fun liveWindow(playlist: String, baseUrl: String): CopyWindow {
        val parsed = parse(playlist, baseUrl)
        return CopyWindow(baseUrl, parsed.live.filterNotNull(), parsed.livePrefetch, ads = parsed.ads.lastOrNull() != false, endSeconds = parsed.endSeconds)
    }

    /**
     * Those of Twitch's low-latency lines (`#EXT-X-TWITCH-PREFETCH`, the segments being made right now) that are the
     * stream's own. When a break is about to start, Twitch lists the ad's first segment there too, after the stream's
     * and behind the ad's markers.
     */
    fun livePrefetch(playlist: String): List<String> = parse(playlist).livePrefetch

    // ---- Parsing -----------------------------------------------------------------------------------------------

    private const val EXTINF = "#EXTINF"
    internal const val MEDIA_SEQUENCE = "#EXT-X-MEDIA-SEQUENCE:"
    internal const val DISC_SEQUENCE = "#EXT-X-DISCONTINUITY-SEQUENCE:"
    internal const val DISCONTINUITY = "#EXT-X-DISCONTINUITY"
    internal const val PROGRAM_DATE_TIME = "#EXT-X-PROGRAM-DATE-TIME:"
    internal const val GAP = "#EXT-X-GAP"
    private const val LIVE_SEQUENCE = "#EXT-X-TWITCH-LIVE-SEQUENCE:"
    private const val TOTAL_SECONDS = "#EXT-X-TWITCH-TOTAL-SECS:"
    private const val PREFETCH = "#EXT-X-TWITCH-PREFETCH:"
    private const val DATERANGE = "#EXT-X-DATERANGE:"
    private const val MAP = "#EXT-X-MAP:"
    private const val AD_SIGNIFIER = "stitched"

    /** Tags that belong to the segment after them; everything before the first of these is the header. */
    private val SEGMENT_TAGS = listOf(
        EXTINF, PROGRAM_DATE_TIME, "#EXT-X-BYTERANGE", "#EXT-X-KEY", MAP, GAP, "#EXT-X-BITRATE", "#EXT-X-PART:",
    )

    /**
     * [start]: its PROGRAM-DATE-TIME; without one, counted on from the last one before it (as Streamlink does;
     * Twitch's ads take the place of live time, so this holds across breaks).
     */
    internal class Segment(
        val uri: String,
        val title: String,
        val duration: Double,
        val start: Instant?,
        val discontinuity: Boolean,
        val map: String?,
        /** The live number Twitch gives right before it (or in the header, for the first live segment). */
        val liveTag: Long?,
    ) {
        val titledLive: Boolean = title.startsWith("live", ignoreCase = true)
        val end: Instant? get() = start?.plusMillis((duration * 1_000).toLong())
    }

    internal class Parsed(
        val header: List<String>,
        private val dateRanges: List<String>,
        val segments: List<Segment>,
        /** The PREFETCH lines before any marker of something else than the stream (see [livePrefetch]). */
        private val prefetch: List<String>,
        val mediaSequence: Long,
        val discontinuitySequence: Long,
    ) {
        /** How long the broadcast had run at the end of the playlist, where Twitch says so. */
        val endSeconds: Double? get() = header.firstOrNull { it.startsWith(TOTAL_SECONDS) }?.substringAfter(':')?.trim()?.toDoubleOrNull()

        /** The stitched-ad ones of [dateRanges] (those whose times can be read). */
        val adRanges: List<AdRange> = dateRanges.mapNotNull(::adRange)

        /** Twitch titles its stream's segments "live"; a playlist that doesn't (a proxy's rewrite) has no title rule. */
        private val usesLiveTitles: Boolean = segments.any { it.titledLive }

        /** Which of [segments] are ads. */
        val ads: List<Boolean> = segments.map(::isAd)

        /** [segments] as live segments, null in place of the ads. */
        val live: List<LiveSegment?> = run {
            // The tag counts the live segments from the next one on, not the ads (whether it stands before or after them).
            var next: Long? = null
            segments.mapIndexed { i, s ->
                if (s.liveTag != null) next = s.liveTag
                if (ads[i]) {
                    // Ads between live segments: how much of the stream they cover isn't known without a new tag.
                    if (i > 0 && !ads[i - 1]) next = s.liveTag
                    null
                } else {
                    LiveSegment(s.uri, s.duration, s.start?.toEpochMilli(), next, s.map, s.discontinuity).also { next = next?.plus(1) }
                }
            }
        }

        /** There is an ad marker whose times can't be read: then the worst is assumed. */
        private val unreadable: Boolean = dateRanges.count { AD_SIGNIFIER in it } > adRanges.size

        /** See [adUpcomingOrOngoing]. */
        val adAhead: Boolean = run {
            val last = segments.lastOrNull()
            when {
                unreadable -> true
                last == null -> adRanges.isNotEmpty()
                ads.last() -> true
                adRanges.isEmpty() -> false
                else -> {
                    val end = last.end
                    end == null || adRanges.any { it.end == null || it.end.isAfter(end) || !it.start.isBefore(end) }
                }
            }
        }

        val livePrefetch: List<String> = run {
            val last = segments.lastOrNull()
            if (last == null || ads.last() || unreadable) return@run emptyList()
            if (adRanges.isEmpty()) return@run prefetch
            val length = (last.duration * 1_000).toLong()
            val from = last.end ?: return@run emptyList()
            // Up to the first whose middle lies in an ad.
            val until = prefetch.indices.firstOrNull { i ->
                val middle = from.plusMillis(i * length + length / 2)
                adRanges.any { !middle.isBefore(it.start) && (it.end == null || middle.isBefore(it.end)) }
            }
            prefetch.take(until ?: prefetch.size)
        }

        /**
         * Ads have a title other than "live" (`Amazon|…`). An empty title counts as an ad too when the playlist titles
         * its other segments "live" (`vaft` treats every segment without ",live" as an ad); in a playlist without
         * titles at all (rewritten by a proxy) it doesn't, or the whole stream would be cut.
         *
         * An ad's DATERANGE runs a little past its last segment, so the first live segment after it starts inside the
         * range: covered for less than half, it isn't the ad.
         */
        private fun isAd(segment: Segment): Boolean {
            if (segment.title.isEmpty() && usesLiveTitles) return true
            if (segment.title.isNotEmpty() && !segment.titledLive) return true
            val start = segment.start ?: return false
            val middle = start.plusMillis((segment.duration * 500).toLong())
            return adRanges.any { start in it && middle in it }
        }
    }

    /** [baseUrl]: relative URIs are resolved against it (left as they are without). */
    internal fun parse(text: String, baseUrl: String? = null): Parsed {
        val base = baseUrl?.toHttpUrlOrNull()
        fun absolute(uri: String) = base?.resolve(uri)?.toString() ?: uri
        val header = mutableListOf<String>()
        val dateRanges = mutableListOf<String>()
        val segments = mutableListOf<Segment>()
        val prefetch = mutableListOf<String>()
        var inHeader = true
        // Of the segment being read:
        var extinf: String? = null
        var start: Instant? = null
        var discontinuity = false
        var liveTag: Long? = null
        // Carried over from one to the next:
        var nextStart: Instant? = null
        var map: String? = null
        // After the last segment: something other than the stream follows, so do its prefetch lines.
        var foreign = false
        for (raw in text.lineSequence()) {
            val line = raw.trim()
            if (line.isEmpty()) continue
            when {
                !line.startsWith("#") -> {
                    val duration = extinf?.substringBefore(',')?.trim()?.toDoubleOrNull() ?: 0.0
                    val segment = Segment(
                        absolute(line), extinf?.substringAfter(',', "")?.trim().orEmpty(), duration, start ?: nextStart, discontinuity, map, liveTag,
                    )
                    segments += segment
                    nextStart = segment.end
                    inHeader = false
                    extinf = null
                    start = null
                    discontinuity = false
                    liveTag = null
                    foreign = false
                    prefetch.clear()
                }
                line.startsWith(DATERANGE) -> {
                    dateRanges += line
                    if (AD_SIGNIFIER in line) foreign = true
                }
                line.startsWith(PREFETCH) -> if (!foreign) line.substringAfter(PREFETCH).trim().takeIf { it.isNotEmpty() }?.let { prefetch += absolute(it) }
                line.startsWith(LIVE_SEQUENCE) -> {
                    liveTag = line.substringAfter(':').trim().toLongOrNull()
                    if (inHeader) header += line
                }
                line == DISCONTINUITY || SEGMENT_TAGS.any { line.startsWith(it) } -> {
                    inHeader = false
                    when {
                        line == DISCONTINUITY -> {
                            discontinuity = true
                            foreign = true
                        }
                        line.startsWith("$EXTINF:") -> extinf = line.substringAfter(':')
                        line.startsWith(PROGRAM_DATE_TIME) -> start = parseInstant(line.substringAfter(':'))
                        line.startsWith(MAP) -> {
                            map = MAP_URI.replace(line) { "URI=\"${absolute(it.groupValues[1])}\"" }
                            foreign = true
                        }
                    }
                }
                inHeader -> header += line
            }
        }
        fun headerNumber(prefix: String) =
            header.firstOrNull { it.startsWith(prefix) }?.substringAfter(':')?.trim()?.toLongOrNull() ?: 0L
        return Parsed(header, dateRanges, segments, prefetch, headerNumber(MEDIA_SEQUENCE), headerNumber(DISC_SEQUENCE))
    }

    /**
     * A stitched-ad DATERANGE. One without an end (no DURATION, PLANNED-DURATION or END-DATE; not seen from Twitch
     * so far) still announces a break (roll type, the early backup search, no prefetch), but marks no segments:
     * "everything after its start" would cut the stream itself for as long as the tag stays in the playlist, so
     * there the segment titles decide, as in `vaft`, which goes by titles alone.
     */
    internal class AdRange(val start: Instant, val end: Instant?, val rollType: String?) {
        operator fun contains(t: Instant) = end != null && !t.isBefore(start) && t.isBefore(end)
    }

    private val ROLL_TYPE = Regex(""""(PREROLL|MIDROLL)"""", RegexOption.IGNORE_CASE)
    private val MAP_URI = Regex("""URI="([^"]*)"""")

    private fun adRange(line: String): AdRange? {
        val attrs = hlsAttributes(line)
        val isAd = attrs["CLASS"] == "twitch-stitched-ad" || attrs["ID"]?.startsWith("stitched-ad-") == true
        if (!isAd) return null
        val start = attrs["START-DATE"]?.let(::parseInstant) ?: return null
        val seconds = (attrs["DURATION"] ?: attrs["PLANNED-DURATION"])?.toDoubleOrNull()
        val end = seconds?.let { start.plusMillis((it * 1000).toLong()) } ?: attrs["END-DATE"]?.let(::parseInstant)
        return AdRange(start, end, attrs["X-TV-TWITCH-AD-ROLL-TYPE"])
    }

    internal fun parseInstant(text: String): Instant? = runCatching { Instant.parse(text.trim()) }.getOrNull()
        ?: runCatching { OffsetDateTime.parse(text.trim()).toInstant() }.getOrNull()
}
