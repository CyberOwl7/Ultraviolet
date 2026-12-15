package app.ultraviolet.twitch.playback

import java.time.Instant
import java.time.OffsetDateTime
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** What [AdFilter.filter] found in one media playlist. */
data class AdScan(
    /** The playlist to hand to the player: unchanged when [removed] is false. */
    val playlist: String,
    val adSegments: Int,
    val liveSegments: Int,
    /** True when ad segments were taken out or replaced. */
    val removed: Boolean,
    /** When the current ad break should end, if Twitch said so (from the ad's DATERANGE). */
    val adBreakEndsAt: Instant?,
    /** "PREROLL" or "MIDROLL" when Twitch said so. */
    val rollType: String?,
    /** Ad segments swapped for segments of an ad-free backup stream. */
    val replaced: Int = 0,
    /** The #EXT-X-MEDIA-SEQUENCE of [playlist]. */
    val mediaSequence: Long = 0,
    /** URLs of the ad segments in the original playlist. */
    val adSegmentUris: List<String> = emptyList(),
    /** Twitch announced stitched ads (also just before the first ad segment shows up). */
    val adSignalled: Boolean = false,
    /** The ad segments in it have a PROGRAM-DATE-TIME (needed to fill them from a backup stream). */
    val adsHaveTimes: Boolean = true,
    /** When each ad slot that couldn't be filled starts (those with a time). */
    val unfilledAdTimes: List<Instant> = emptyList(),
    /**
     * Every ad slot that couldn't be filled comes after the last one that was: the backup copy just hasn't got
     * the newest moment yet (it's a little behind), rather than not lining up.
     */
    val unfilledOnlyAtTail: Boolean = false,
) {
    val isAdBreak: Boolean get() = adSegments > 0

    /** Every ad slot was filled from the backup stream, so the stream keeps playing. */
    val fullyReplaced: Boolean get() = adSegments > 0 && replaced == adSegments
}

/** A segment of an ad-free backup stream, to play in place of an ad. */
data class Replacement(val uri: String, val durationSeconds: Double)

/** A live (non-ad) segment of a media playlist. */
data class LiveSegment(val programDateTime: Instant, val durationSeconds: Double, val uri: String)

/**
 * Finds and (optionally) removes the ads Twitch stitches into a live stream's HLS media playlist, the way
 * Streamlink's `--twitch-disable-ads` does. During an ad break the player gets no new segments and waits; the
 * stream continues when the live segments come back.
 *
 * Twitch marks ad segments in two ways, both checked: an `#EXTINF` title other than "live" (ads are titled
 * "Amazon|…"; an empty title among "live" ones counts too), and `#EXT-X-DATERANGE` entries of class
 * "twitch-stitched-ad" covering the segment's `#EXT-X-PROGRAM-DATE-TIME` (only ranges with an end: see AdRange).
 *
 * With [replace], an ad segment is instead swapped for the backup stream's segment of the same moment (by
 * `#EXT-X-PROGRAM-DATE-TIME`), keeping its place and number and Twitch's own discontinuity markers around the
 * break, so the stream keeps playing. Ad slots without a backup segment yet are removed as below.
 *
 * HLS players identify segments by their position after `#EXT-X-MEDIA-SEQUENCE`, so segments can only be cut from
 * the ends: ads at the tail (a break just started) are left out; ads at the head (a break ending) are dropped and
 * the media sequence (and discontinuity sequence) moved on by as much. That keeps every live segment's number the
 * same across playlist refreshes.
 */
object AdFilter {
    fun filter(
        playlist: String,
        remove: Boolean,
        now: Instant = Instant.now(),
        replace: ((Instant) -> Replacement?)? = null,
        minMediaSequence: Long = Long.MIN_VALUE,
    ): AdScan {
        if ("#EXTINF" !in playlist) return AdScan(playlist, 0, 0, false, null, null) // master playlist
        val parsed = parse(playlist)
        val ranges = parsed.dateRanges.mapNotNull(::adRange)
        val titled = parsed.usesLiveTitles
        val isAd = parsed.segments.map { seg -> isAd(seg, ranges, titled) }
        val ads = isAd.count { it }
        val live = isAd.size - ads
        val endsAt = ranges.mapNotNull { it.end }.maxOrNull()?.takeIf { it.isAfter(now) || ads > 0 }
        val rollType = ranges.firstNotNullOfOrNull { it.rollType }
            ?: ROLL_TYPE.find(playlist)?.groupValues?.get(1)?.uppercase()
        val adUris = parsed.segments.filterIndexed { i, _ -> isAd[i] }.map { it.uri }
        // "stitched" is what TwitchAdSolutions looks for: it appears in the ad DATERANGEs and segment titles.
        val signalled = ads > 0 || AD_SIGNIFIER in playlist
        val haveTimes = parsed.segments.filterIndexed { i, _ -> isAd[i] }.all { it.programDateTime != null }
        fun scan(text: String, removed: Boolean, replaced: Int, seq: Long, unfilled: List<Instant>, tailOnly: Boolean) =
            AdScan(text, ads, live, removed, endsAt, rollType, replaced, seq, adUris, signalled, haveTimes, unfilled, tailOnly)
        if (ads == 0 || !remove) {
            val adTimes = parsed.segments.filterIndexed { i, _ -> isAd[i] }.mapNotNull { it.programDateTime }
            return scan(playlist, false, 0, parsed.mediaSequence, adTimes, false)
        }

        // Fill what we can from the backup stream; only the ad slots left over are cut.
        var replaced = 0
        val segments = parsed.segments.mapIndexed { i, seg ->
            val pdt = seg.programDateTime
            val r = if (isAd[i] && replace != null && pdt != null) replace(pdt) else null
            if (r == null) {
                seg
            } else {
                replaced++
                seg.replacedBy(r)
            }
        }
        val unresolved = segments.mapIndexed { i, seg -> isAd[i] && !seg.isReplacement }
        val lastFilled = segments.indexOfLast { it.isReplacement }
        val tailOnly = replaced > 0 && unresolved.withIndex().none { (i, u) -> u && i < lastFilled }
        val unfilledTimes = segments.filterIndexed { i, _ -> unresolved[i] }.mapNotNull { it.programDateTime }
        var cut = cut(unresolved)
        // Never hand out a segment number the player was already told is gone (a slot cut earlier stays cut,
        // even if a backup segment for it turns up later).
        val mustDrop = if (minMediaSequence <= parsed.mediaSequence) 0
        else minOf(minMediaSequence - parsed.mediaSequence, segments.size.toLong()).toInt()
        if (mustDrop > cut.dropHead) cut = Cut(mustDrop, maxOf(cut.keepUntil, mustDrop))
        val result = serialize(parsed, segments, cut)
        return scan(result, true, replaced, parsed.mediaSequence + cut.dropHead, unfilledTimes, tailOnly)
    }

    /**
     * Whether a stitched ad is still coming or playing at the end of [playlist]: an ad-titled segment, or an ad
     * DATERANGE that ends after the last segment does. A DATERANGE of a break that is over (it stays in the
     * playlist for a while) doesn't count.
     */
    fun adUpcomingOrOngoing(playlist: String): Boolean {
        if (AD_SIGNIFIER !in playlist) return false
        val parsed = parse(playlist)
        val ranges = parsed.dateRanges.mapNotNull(::adRange)
        // An ad marker whose times can't be read: assume the worst.
        if (parsed.dateRanges.count { AD_SIGNIFIER in it } > ranges.size) return true
        val last = parsed.segments.lastOrNull() ?: return ranges.isNotEmpty()
        if (isAd(last, ranges, parsed.usesLiveTitles)) return true
        val lastEnd = last.programDateTime?.plusMillis((last.duration * 1000).toLong()) ?: return true
        return ranges.any { it.end == null || it.end.isAfter(lastEnd) || !it.start.isBefore(lastEnd) }
    }

    /** The live segments of a media playlist (relative URIs resolved against [baseUrl]). */
    fun liveSegments(playlist: String, baseUrl: String? = null): List<LiveSegment> {
        val parsed = parse(playlist)
        val ranges = parsed.dateRanges.mapNotNull(::adRange)
        val base = baseUrl?.toHttpUrlOrNull()
        val titled = parsed.usesLiveTitles
        return parsed.segments.mapNotNull { seg ->
            val pdt = seg.programDateTime ?: return@mapNotNull null
            if (isAd(seg, ranges, titled)) return@mapNotNull null
            LiveSegment(pdt, seg.duration, base?.resolve(seg.uri)?.toString() ?: seg.uri)
        }
    }

    private class Cut(val dropHead: Int, val keepUntil: Int)

    /** Where to cut so that no [unresolved] segment remains and live segments keep their numbers. */
    private fun cut(unresolved: List<Boolean>): Cut {
        val n = unresolved.size
        val lastAd = unresolved.lastIndexOf(true)
        if (lastAd < 0) return Cut(0, n)
        if (lastAd < n - 1) return Cut(lastAd + 1, n)
        var tailStart = n - 1
        while (tailStart > 0 && unresolved[tailStart - 1]) tailStart--
        return Cut(unresolved.subList(0, tailStart).lastIndexOf(true) + 1, tailStart)
    }

    private fun serialize(parsed: Parsed, segments: List<Segment>, cut: Cut): String {
        val dropHead = cut.dropHead
        val kept = segments.subList(dropHead, cut.keepUntil)
        val discontinuitiesDropped = segments.subList(0, dropHead).count { it.discontinuity }

        val out = StringBuilder()
        var wroteDiscSeq = false
        for (line in parsed.header) {
            when {
                line.startsWith(MEDIA_SEQUENCE) ->
                    out.append(MEDIA_SEQUENCE).append(parsed.mediaSequence + dropHead)
                line.startsWith(DISC_SEQUENCE) -> {
                    out.append(DISC_SEQUENCE).append(parsed.discontinuitySequence + discontinuitiesDropped)
                    wroteDiscSeq = true
                }
                else -> out.append(line)
            }
            out.append('\n')
        }
        if (!parsed.header.any { it.startsWith(MEDIA_SEQUENCE) }) {
            out.append(MEDIA_SEQUENCE).append(parsed.mediaSequence + dropHead).append('\n')
        }
        if (!wroteDiscSeq && discontinuitiesDropped > 0) {
            out.append(DISC_SEQUENCE).append(parsed.discontinuitySequence + discontinuitiesDropped).append('\n')
        }
        parsed.dateRanges.forEach { out.append(it).append('\n') }
        for (seg in kept) {
            seg.tags.forEach { out.append(it).append('\n') }
            out.append(seg.uri).append('\n')
        }
        parsed.trailer.forEach { out.append(it).append('\n') }
        // Twitch's low-latency lines are the segments after the playlist's last one: only when that is a live
        // segment of the stream itself (and kept) can they be live too.
        val tail = segments.lastOrNull()
        if (tail != null && cut.keepUntil == segments.size && !tail.isReplacement && tail.title.startsWith("live", ignoreCase = true)) {
            parsed.prefetch.forEach { out.append(it).append('\n') }
        }
        return out.toString()
    }

    // ---- Parsing -----------------------------------------------------------------------------------------------

    private const val MEDIA_SEQUENCE = "#EXT-X-MEDIA-SEQUENCE:"
    private const val AD_SIGNIFIER = "stitched"
    private const val DISC_SEQUENCE = "#EXT-X-DISCONTINUITY-SEQUENCE:"

    /** Tags that belong to the segment after them; everything before the first of these is the header. */
    private val SEGMENT_TAGS = listOf(
        "#EXTINF", "#EXT-X-PROGRAM-DATE-TIME", "#EXT-X-DISCONTINUITY:", "#EXT-X-BYTERANGE", "#EXT-X-KEY",
        "#EXT-X-MAP", "#EXT-X-GAP", "#EXT-X-BITRATE", "#EXT-X-PART:",
    )

    /**
     * [impliedTime]: when the segment starts if it has no PROGRAM-DATE-TIME of its own, counted on from the last
     * one before it (as Streamlink does; Twitch's ads take the place of live time, so this holds across breaks).
     */
    private class Segment(
        val tags: List<String>,
        val uri: String,
        val isReplacement: Boolean = false,
        impliedTime: Instant? = null,
    ) {
        val title: String = tags.firstOrNull { it.startsWith("#EXTINF:") }?.substringAfter(',', "")?.trim() ?: ""
        val duration: Double = tags.firstOrNull { it.startsWith("#EXTINF:") }
            ?.substringAfter(':')?.substringBefore(',')?.trim()?.toDoubleOrNull() ?: 0.0
        val programDateTime: Instant? = tags.firstOrNull { it.startsWith("#EXT-X-PROGRAM-DATE-TIME:") }
            ?.substringAfter(':')?.let(::parseInstant) ?: impliedTime
        val discontinuity: Boolean = tags.any { it == "#EXT-X-DISCONTINUITY" }

        /** The same slot (time, discontinuity markers) playing [r] instead. */
        fun replacedBy(r: Replacement) = Segment(
            tags.map { if (it.startsWith("#EXTINF:")) "#EXTINF:%.3f,live".format(java.util.Locale.ROOT, r.durationSeconds) else it },
            r.uri,
            isReplacement = true,
            impliedTime = programDateTime,
        )
    }

    private class Parsed(
        val header: List<String>,
        val dateRanges: List<String>,
        val segments: List<Segment>,
        val trailer: List<String>,
        /** Twitch's #EXT-X-TWITCH-PREFETCH lines, put back only after a live tail (see serialize). */
        val prefetch: List<String>,
        val mediaSequence: Long,
        val discontinuitySequence: Long,
    ) {
        /** Twitch titles its stream's segments "live"; a playlist that doesn't (a proxy's rewrite) has no title rule. */
        val usesLiveTitles: Boolean get() = segments.any { it.title.startsWith("live", ignoreCase = true) }
    }

    private fun parse(text: String): Parsed {
        val header = mutableListOf<String>()
        val dateRanges = mutableListOf<String>()
        val segments = mutableListOf<Segment>()
        val pending = mutableListOf<String>()
        val prefetch = mutableListOf<String>()
        var nextTime: Instant? = null
        var inHeader = true
        for (raw in text.lineSequence()) {
            val line = raw.trim()
            if (line.isEmpty()) continue
            when {
                !line.startsWith("#") -> {
                    val seg = Segment(pending.toList(), line, impliedTime = nextTime)
                    segments += seg
                    nextTime = seg.programDateTime?.plusMillis((seg.duration * 1000).toLong())
                    pending.clear()
                    inHeader = false
                }
                line.startsWith("#EXT-X-DATERANGE:") -> dateRanges += line
                line.startsWith("#EXT-X-TWITCH-PREFETCH:") -> prefetch += line
                line == "#EXT-X-DISCONTINUITY" || SEGMENT_TAGS.any { line.startsWith(it) } -> {
                    inHeader = false
                    pending += line
                }
                inHeader -> header += line
                else -> pending += line
            }
        }
        fun headerNumber(prefix: String) =
            header.firstOrNull { it.startsWith(prefix) }?.substringAfter(':')?.trim()?.toLongOrNull() ?: 0L
        return Parsed(
            header, dateRanges, segments, pending.toList(), prefetch,
            headerNumber(MEDIA_SEQUENCE), headerNumber(DISC_SEQUENCE),
        )
    }

    /**
     * A stitched-ad DATERANGE. One without an end (no DURATION, PLANNED-DURATION or END-DATE; not seen from Twitch
     * so far) still announces a break (roll type, the early backup search, no prefetch), but marks no segments:
     * "everything after its start" would cut the stream itself for as long as the tag stays in the playlist, so
     * there the segment titles decide, as in `vaft`, which goes by titles alone.
     */
    private class AdRange(val start: Instant, val end: Instant?, val rollType: String?) {
        operator fun contains(t: Instant) = end != null && !t.isBefore(start) && t.isBefore(end)
    }

    private val ROLL_TYPE = Regex(""""(PREROLL|MIDROLL)"""", RegexOption.IGNORE_CASE)

    private fun adRange(line: String): AdRange? {
        val attrs = hlsAttributes(line)
        val isAd = attrs["CLASS"] == "twitch-stitched-ad" || attrs["ID"]?.startsWith("stitched-ad-") == true
        if (!isAd) return null
        val start = attrs["START-DATE"]?.let(::parseInstant) ?: return null
        val seconds = (attrs["DURATION"] ?: attrs["PLANNED-DURATION"])?.toDoubleOrNull()
        val end = seconds?.let { start.plusMillis((it * 1000).toLong()) } ?: attrs["END-DATE"]?.let(::parseInstant)
        return AdRange(start, end, attrs["X-TV-TWITCH-AD-ROLL-TYPE"])
    }

    /**
     * Ads have a title other than "live" (`Amazon|…`). An empty title counts as an ad too when the playlist titles
     * its other segments "live" (`vaft` treats every segment without ",live" as an ad); in a playlist without
     * titles at all (rewritten by a proxy) it doesn't, or the whole stream would be cut.
     */
    private fun isAd(segment: Segment, ranges: List<AdRange>, usesLiveTitles: Boolean): Boolean {
        if (segment.title.isEmpty() && usesLiveTitles) return true
        if (segment.title.isNotEmpty() && !segment.title.startsWith("live", ignoreCase = true)) return true
        val t = segment.programDateTime ?: return false
        return ranges.any { t in it }
    }

    private fun parseInstant(text: String): Instant? = runCatching { Instant.parse(text.trim()) }.getOrNull()
        ?: runCatching { OffsetDateTime.parse(text.trim()).toInstant() }.getOrNull()
}
