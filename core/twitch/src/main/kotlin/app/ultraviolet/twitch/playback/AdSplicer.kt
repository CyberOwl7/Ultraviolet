package app.ultraviolet.twitch.playback

import java.time.Instant
import java.util.Locale
import java.util.TreeMap
import kotlin.math.abs
import kotlin.math.roundToInt

/** What [AdSplicer.splice] made of one media playlist. */
data class Splice(
    /** The playlist to hand to the player; the very same text when there was nothing to do. */
    val playlist: String,
    /** The newest segment in it comes from the ad-free copy. */
    val onCopy: Boolean = false,
    /** It comes from the stream's recording: what plays is some way behind live, whatever its times say. */
    val onRecording: Boolean = false,
    /** How much older (ms) what the recording shows is than its times say; null: not on it, or nothing tells. */
    val recordingBehindMs: Long? = null,
    /** Ads are in the way and nothing gets past them: no copy, or it lacks the next moment. The player waits. */
    val starved: Boolean = false,
    /** What comes next has to come from the copy: the sooner its newest segments are known, the better. */
    val needsCopy: Boolean = false,
    /** The copy can't go on where the stream left off: nothing tells which moment its segments hold, or another container. */
    val misaligned: Boolean = false,
    /** It ends with the segments that are still being made (Twitch's low latency). */
    val lowLatency: Boolean = false,
)

/**
 * Takes the ads out of a live stream's media playlists and plays the stream on from an ad-free copy of it meanwhile.
 *
 * It goes by what is *in* the segments, not by the slots Twitch's ads take: from the last segment given, the playlist
 * continues with whichever source has the next moment of the broadcast, the stream itself or the copy, until the
 * stream has it again. So nothing plays twice or is skipped, although ad segments and the stream's don't have the same
 * lengths (every ad ends with a short segment); a break in which Twitch stops adding segments doesn't run dry; and the
 * low-latency segments go on through the break, from the copy, so the distance to live stays the same. Which moment a
 * segment holds goes by its number in the broadcast ([LiveSegment.liveNumber]), or by its time where Twitch gives none.
 *
 * Without a copy the playlist just ends before the ads: the player waits. (Every [PULSE_MS] it gets a tiny segment
 * with nothing in it: Media3 gives up on a playlist that doesn't grow.) When what comes next is more than
 * [MAX_SKIP_MS] further on, the playlist starts over there with numbers the player hasn't had, which tells it that it
 * fell behind (it starts again at the live edge); a smaller hole is played over.
 *
 * The copy may be the stream's recording ([CopyWindow.recording]), which is 14 to 34 s behind. Its times don't matter:
 * its newest 10 to 20 s are listed after the last segment given, as if they came next (so the picture jumps back
 * a little rather than stand still), then whatever is added to it, and once the stream is back the playlist starts
 * over there.
 *
 * HLS players know a segment by its number (its place after `#EXT-X-MEDIA-SEQUENCE`) and time the ones after a
 * playlist's first by adding up lengths, so each segment given keeps its number and time for good. After a break
 * Twitch's own numbers and times are off by what the break changed: its playlists are given with that difference on
 * them from then on ([Track]). Before a stream's first break they are handed on untouched.
 *
 * One splicer holds the playlists of all copies and qualities of one stream; a copy's times are brought onto the
 * clock of the first one seen ([clock]), so a player that switches between copies lands on the same moment.
 */
class AdSplicer {
    private class Entry(
        val segment: LiveSegment,
        val source: String,
        val number: Long,
        /** The discontinuity sequence it plays in (its own marker, [discontinuity], counted). */
        val discontinuities: Long,
        val discontinuity: Boolean,
        /** Its `#EXT-X-PROGRAM-DATE-TIME` as given to the player (null: Twitch gave none). */
        val timeMs: Long?,
        /** Nothing is in it: see [PULSE_MS]. [segment] is still the last one that was given, for what comes after. */
        val pulse: Boolean = false,
    ) {
        /** When what follows on it starts, on the player's clock. */
        val endMs: Long? get() = timeMs?.plus(if (pulse) PULSE_LENGTH_MS else segment.durationMs)
    }

    /** What was last given for one playlist URL, and what to add to the numbers and times Twitch gives there. */
    private class Track {
        var given: List<Entry> = emptyList()
        /** The segments still being made that were listed after [given] last time. */
        var ahead: Making? = null
        /** When something was last added to it. */
        var grewAt = 0L
        /** The last segment given is the recording's. */
        var recording = false
        /** See [Splice.recordingBehindMs]; set when it goes over to the recording. */
        var recordingBehindMs: Long? = null
        /** How long the broadcast had run where the stream itself left off (the end of the last playlist without ads). */
        var endSeconds: Double? = null
        /** The last playlist given was put together here, not Twitch's own. */
        var spliced = false
        var numbers = 0L
        var discontinuities = 0L
        var timeMs = 0L
    }

    /**
     * By URL. They outlive a reload: two players may read the same playlist for a moment (a second one taking over),
     * and both have to be told the same. A new session at Twitch has URLs of its own.
     */
    private val tracks = object : LinkedHashMap<String, Track>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Track>?) = size > MAX_TRACKS
    }

    /** Live number → the time given for it: see the class comment. */
    private val clock = TreeMap<Long, Long>()

    /** Some playlist is no longer given with Twitch's own numbers and times. */
    val altered: Boolean
        @Synchronized get() = tracks.values.any { it.spliced || it.numbers != 0L || it.discontinuities != 0L }

    /** A new stream. */
    @Synchronized
    fun clear() {
        tracks.clear()
        clock.clear()
    }

    /**
     * [playlist] (at [url]) without its ads, continued from [copy] if there is one. [lowLatency]: the segments still
     * being made are listed too (as LowLatencyPlaylist does for a playlist handed on untouched). [now]: any clock (ms).
     */
    @Synchronized
    fun splice(
        url: String,
        playlist: String,
        copy: CopyWindow? = null,
        lowLatency: Boolean = false,
        now: Long = System.nanoTime() / 1_000_000,
    ): Splice {
        if ("#EXTINF" !in playlist || "#EXT-X-ENDLIST" in playlist) return Splice(playlist)
        val parsed = AdFilter.parse(playlist)
        val live = parsed.live.filterNotNull()
        val track = tracks.getOrPut(url) { Track() }
        checkClock(live)
        if (live.size == parsed.segments.size && !parsed.adAhead && (!track.spliced || rejoin(track, parsed, live))) {
            return Splice(handOn(track, parsed, live, playlist))
        }
        track.spliced = true
        if (live.size == parsed.segments.size) track.endSeconds = parsed.endSeconds
        // Nothing tells how the stream's segments follow on the last one given (no times, no numbers): by Twitch's own.
        if (!track.recording && track.given.isNotEmpty() && live.isNotEmpty() && gapMs(live.last(), track.given.last()) == null) track.given = emptyList()
        val usable = copy?.takeIf { it.segments.isNotEmpty() && fits(it, track, live) }
        if (track.given.isEmpty()) start(track, parsed, usable)
        if (track.given.isEmpty()) return Splice(write(parsed, emptyList(), emptyList(), null, EMPTY_TARGET_SECONDS), starved = true, needsCopy = true)
        val before = track.given.last().number
        val starved = when {
            track.recording -> !fromRecording(track, parsed, usable, now)
            !extend(track, parsed, live, usable?.takeIf { !it.recording }) -> usable?.recording != true || !fromRecording(track, parsed, usable, now)
            // Ads come next, and there is no live copy to go on with: don't wait for the first of them to be listed.
            usable?.recording == true && parsed.adAhead && (lowLatency || parsed.livePrefetch.isEmpty()) -> {
                track.ahead = if (lowLatency) stillBeingMade(track.given.last(), parsed, live, null) else null
                keepAhead(track)
                !fromRecording(track, parsed, usable, now)
            }
            else -> false
        }
        if (track.given.last().number != before || track.grewAt == 0L) {
            track.grewAt = now
        } else if (now - track.grewAt >= (if (track.recording) RECORDING_PULSE_MS else PULSE_MS)) {
            track.grewAt = now
            pulse(track)
        }
        track.given = track.given.takeLast(WINDOW)
        remember(track)
        val last = track.given.last()
        val making = if (lowLatency) stillBeingMade(last, parsed, live, usable) else null
        track.ahead = making
        return Splice(
            write(parsed, track.given, making?.segments.orEmpty(), making?.source, if (track.recording) RECORDING_TARGET_SECONDS else null),
            onCopy = last.source != MAIN,
            onRecording = track.recording,
            recordingBehindMs = track.recordingBehindMs.takeIf { track.recording },
            starved = starved,
            needsCopy = last.source != MAIN || parsed.live.lastOrNull() == null || (parsed.adAhead && parsed.livePrefetch.isEmpty()),
            misaligned = copy != null && usable == null && copy.segments.isNotEmpty() && !copy.recording,
            lowLatency = making?.segments?.isNotEmpty() == true,
        )
    }

    // ---- No ads ------------------------------------------------------------------------------------------------

    /** Twitch's own playlist, with this URL's differences on it; the same text while there are none. */
    private fun handOn(track: Track, parsed: AdFilter.Parsed, live: List<LiveSegment>, playlist: String): String {
        if (track.given.isEmpty() && !track.spliced) track.timeMs = clockDifference(live)
        track.spliced = false
        track.recording = false
        track.ahead = null
        track.grewAt = 0L
        var discontinuities = parsed.discontinuitySequence + track.discontinuities
        track.given = live.mapIndexed { i, s ->
            if (s.discontinuity) discontinuities++
            Entry(s, MAIN, parsed.mediaSequence + i + track.numbers, discontinuities, s.discontinuity, s.startMs?.plus(track.timeMs))
        }
        remember(track)
        if (track.numbers == 0L && track.discontinuities == 0L && track.timeMs == 0L) return playlist
        return buildString(playlist.length + 64) {
            val header = parsed.mediaSequence + track.numbers to parsed.discontinuitySequence + track.discontinuities
            var headerWritten = false
            for (raw in playlist.lineSequence()) {
                val line = raw.trim()
                when {
                    line.isEmpty() || line.startsWith(AdFilter.DISC_SEQUENCE) || line.startsWith(AdFilter.MEDIA_SEQUENCE) -> continue
                    line.startsWith(AdFilter.PROGRAM_DATE_TIME) -> {
                        val time = AdFilter.parseInstant(line.substringAfter(':'))
                        append(if (time == null) line else AdFilter.PROGRAM_DATE_TIME + time.plusMillis(track.timeMs))
                    }
                    else -> append(line)
                }
                append('\n')
                if (!headerWritten) {
                    headerWritten = true
                    appendHeader(header.first, header.second)
                }
            }
        }
    }

    /**
     * The ads have left Twitch's playlist after it was spliced: what its numbers and times are off by now, so that the
     * segments already given keep theirs. False while it is still older than what was given (keep what we have).
     */
    private fun rejoin(track: Track, parsed: AdFilter.Parsed, live: List<LiveSegment>): Boolean {
        val last = track.given.lastOrNull() ?: return true
        var discontinuities = parsed.discontinuitySequence
        val inPlaylist = live.map { s -> if (s.discontinuity) discontinuities++; discontinuities }
        fun line(i: Int, number: Long, discontinuitySequence: Long, timeMs: Long?) {
            track.numbers = number - (parsed.mediaSequence + i)
            track.discontinuities = discontinuitySequence - inPlaylist[i]
            track.timeMs = (timeMs ?: 0L) - (live[i].startMs ?: timeMs ?: 0L)
        }
        if (track.recording) {
            line(0, last.number + JUMP, last.discontinuities + 1, live[0].startMs?.plus(clockDifference(live)))
            return true
        }
        for (i in live.indices.reversed()) {
            val same = track.given.lastOrNull { isSame(live[i], it) } ?: continue
            line(i, same.number, same.discontinuities, same.endMs?.minus(same.segment.durationMs))
            return true
        }
        val next = live.indexOfFirst { (gapMs(it, last) ?: return@indexOfFirst false) > -last.segment.durationMs / 2 }
        if (next < 0) return live.isEmpty() || gapMs(live.last(), last) == null
        if (gapMs(live[next], last)!! <= MAX_SKIP_MS) {
            line(next, last.number + 1, last.discontinuities + 1, last.endMs)
        } else {
            line(next, last.number + JUMP, last.discontinuities + 1, live[next].startMs)
        }
        return true
    }

    // ---- Around ads --------------------------------------------------------------------------------------------

    /** The first playlist of this URL has an ad in it (a pre-roll, a quality changed during a break). */
    private fun start(track: Track, parsed: AdFilter.Parsed, copy: CopyWindow?) {
        // The stream's own last stretch between ads; with only a segment or two of it, the copy's longer one.
        val end = parsed.live.indexOfLast { it != null }
        var from = end
        while (from > 0 && parsed.live[from - 1] != null) from--
        val own = if (end < 0) emptyList() else parsed.live.subList(from, end + 1).filterNotNull()
        val first = when {
            copy == null || own.size >= MIN_START -> own
            copy.recording -> own.ifEmpty { copy.segments.takeLast(RECORDING_START) }
            else -> copy.segments
        }
        track.recording = copy?.recording == true && first !== own
        track.recordingBehindMs = null
        val source = if (first === own) MAIN else copy!!.source
        val number = if (source == MAIN) parsed.mediaSequence + from else parsed.mediaSequence + parsed.segments.size
        val shift = clockDifference(first)
        var discontinuities = parsed.discontinuitySequence
        track.given = first.mapIndexed { i, s ->
            if (s.discontinuity && i > 0) discontinuities++
            Entry(s, source, number + i, discontinuities, s.discontinuity && i > 0, s.startMs?.plus(shift))
        }
    }

    /**
     * Adds what comes after the last segment given: the stream's own where it has it, else the copy's. False when
     * there are ads and nothing gets past them.
     */
    private fun extend(track: Track, parsed: AdFilter.Parsed, live: List<LiveSegment>, copy: CopyWindow?): Boolean {
        val given = track.given.toMutableList()
        val endsInAd = parsed.live.lastOrNull() == null
        val liveTail = parsed.live.size - 1 - parsed.live.indexOfLast { it == null }

        /** The first of [segments] (from [source]) that is later than the last one given, and by how much. */
        class Next(val segment: LiveSegment, val source: String, val gapMs: Long) {
            val follows = gapMs < given.last().segment.durationMs / 2
        }
        fun after(segments: List<LiveSegment>, source: String): Next? {
            val last = given.last()
            return segments.firstNotNullOfOrNull { s ->
                gapMs(s, last)?.takeIf { it > -last.segment.durationMs / 2 }?.let { Next(s, source, it) }
            }
        }
        fun append(next: Next) {
            val last = given.last()
            val discontinuity = !next.follows || last.pulse || next.source != last.source || next.segment.discontinuity
            if (next.gapMs > MAX_SKIP_MS) {
                given.clear()
                val time = next.segment.startMs?.plus(clockDifference(listOf(next.segment)))
                given += Entry(next.segment, next.source, last.number + JUMP, last.discontinuities + 1, true, time)
            } else {
                given += Entry(
                    next.segment, next.source, last.number + 1, last.discontinuities + (if (discontinuity) 1 else 0), discontinuity, last.endMs,
                )
            }
        }

        while (true) {
            val own = after(live, MAIN)
            if (own != null && own.follows) {
                append(own)
                continue
            }
            // Nothing missing: the playlist simply ends here (and the stream's own next segments are being made).
            if (own == null && !endsInAd && (!parsed.adAhead || parsed.livePrefetch.isNotEmpty())) break
            val other = copy?.let { after(it.segments, it.source) }
            if (other != null && other.follows) {
                append(other)
                continue
            }
            // The stream is just back and the copy hasn't got the moment before that yet: worth waiting for.
            if (own != null && other == null && copy != null && liveTail < 2 && own.gapMs <= MAX_SKIP_MS) {
                track.given = given
                return false
            }
            append(listOfNotNull(other, own).minByOrNull { it.gapMs } ?: break)
        }
        track.given = given
        // A copy that is a little behind the last one given gets there in a moment.
        return !endsInAd || (copy != null && !copy.ads && (gapMs(copy.segments.last(), given.last()) ?: return false) > -COPY_LAG_MS)
    }

    /**
     * Goes on with the stream's recording, or from it: back to the stream once that has some of its own segments
     * again behind the ads, or to a live copy. False when there is nothing (more) in it.
     */
    private fun fromRecording(track: Track, parsed: AdFilter.Parsed, copy: CopyWindow?, now: Long): Boolean {
        fun startOver(segments: List<LiveSegment>, source: String): Boolean {
            val last = track.given.last()
            val shift = clockDifference(segments)
            track.recording = false
            track.given = segments.mapIndexed { i, s ->
                Entry(s, source, last.number + JUMP + i, last.discontinuities + 1, i == 0, s.startMs?.plus(shift))
            }
            return true
        }
        val back = parsed.live.takeLastWhile { it != null }.filterNotNull()
        if (track.recording && back.size >= BACK_FROM_RECORDING && !parsed.adAhead) return startOver(back, MAIN)
        if (copy != null && !copy.recording) return track.recording && !copy.ads && copy.segments.size >= MIN_START && startOver(copy.segments, copy.source)
        val segments = copy?.segments.orEmpty()
        val played = if (track.recording) segments.indexOfLast { it.name == track.given.last().segment.name } else -1
        val more = when {
            played >= 0 -> segments.drop(played + 1)
            // The newest 10 s if the next are due before they have played, else 20 s.
            else -> segments.takeLast(if (behindSeconds(track, copy) in RECORDING_DUE_SOON) 1 else RECORDING_START)
        }
        // Listed from where the stream left off, though it was broadcast before that.
        if (!track.recording && more.isNotEmpty()) {
            track.recordingBehindMs = track.endSeconds?.let { end ->
                copy?.endSeconds?.let { ((end - it + more.sumOf(LiveSegment::durationSeconds)) * 1_000).toLong().coerceAtLeast(0) }
            }
        }
        for (s in more) {
            val last = track.given.last()
            val discontinuity = !track.recording || last.pulse || s.discontinuity
            track.recording = true
            track.given += Entry(s, copy!!.source, last.number + 1, last.discontinuities + (if (discontinuity) 1 else 0), discontinuity, last.endMs)
        }
        return more.isNotEmpty() || (track.recording && now - track.grewAt < RECORDING_LATE_MS)
    }

    /** How far the end of the recording [copy] is behind where the stream itself left off. */
    private fun behindSeconds(track: Track, copy: CopyWindow?): Double = (track.endSeconds ?: return -1.0) - (copy?.endSeconds ?: return -1.0)

    /** The segment's file: the same moment has the same in every quality of a recording. */
    private val LiveSegment.name: String get() = uri.substringAfterLast('/')

    /** See [PULSE_MS]. */
    private fun pulse(track: Track) {
        keepAhead(track)
        track.given += track.given.last().let { Entry(it.segment, it.source, it.number + 1, it.discontinuities, false, it.endMs, pulse = true) }
    }

    /** The segments still being made that the player was told of have their numbers: they stay before what comes next. */
    private fun keepAhead(track: Track) {
        for (s in track.ahead?.segments.orEmpty()) {
            val last = track.given.last()
            val follows = last.segment.run { s.copy(startMs = startMs?.plus(durationMs), liveNumber = liveNumber?.plus(1)) }
            val discontinuity = track.ahead!!.source != last.source
            track.endSeconds = track.endSeconds?.plus(s.durationSeconds)
            track.given += Entry(follows, track.ahead!!.source, last.number + 1, last.discontinuities + (if (discontinuity) 1 else 0), discontinuity, last.endMs)
        }
        track.ahead = null
    }

    private class Making(val segments: List<LiveSegment>, val source: String)

    /** The segments being made right now that follow on [last]: the stream's own, or the copy's if it has more of them. */
    private fun stillBeingMade(last: Entry, parsed: AdFilter.Parsed, live: List<LiveSegment>, copy: CopyWindow?): Making? {
        val length = last.segment.durationSeconds
        if (length <= 0 || length > MAX_GUESS_SECONDS) return null
        fun after(segments: List<LiveSegment>, uris: List<String>, source: String): Making? {
            val newest = segments.lastOrNull() ?: return null
            // A source a moment behind the last one given: the first of its lines are that one, or before it.
            val behind = -((gapMs(newest, last) ?: return null) + last.segment.durationMs)
            if (behind < -last.segment.durationMs / 2) return null
            val more = uris.drop((behind.toDouble() / last.segment.durationMs).roundToInt())
            return Making(more.map { LiveSegment(it, length, startMs = null, map = newest.map) }, source).takeIf { more.isNotEmpty() }
        }
        val own = if (parsed.live.lastOrNull() == null) null else after(live, parsed.livePrefetch, MAIN)
        val other = copy?.let { after(it.segments, it.prefetch, it.source) }
        return if ((other?.segments?.size ?: 0) > (own?.segments?.size ?: 0)) other else own
    }

    /**
     * Whether [copy]'s segments can go on where the stream's end: it is known which moment they hold, and they come in
     * the same container (fMP4 and MPEG-TS can't follow one another in one playlist).
     */
    private fun fits(copy: CopyWindow, track: Track, live: List<LiveSegment>): Boolean {
        val newest = copy.segments.last()
        val ours = track.given.lastOrNull()?.segment ?: live.lastOrNull() ?: return true
        if (copy.recording) return (newest.map == null) == (ours.map == null)
        val comparable = (newest.liveNumber != null && ours.liveNumber != null) || (newest.startMs != null && ours.startMs != null)
        return comparable && (newest.map == null) == (ours.map == null)
    }

    /**
     * [targetSeconds]: the target duration, which is how often the player looks at the playlist again (null: Twitch's,
     * which LowLatencyPlaylist.tightenTargetDuration brings down to the segments' length).
     */
    private fun write(
        parsed: AdFilter.Parsed,
        given: List<Entry>,
        making: List<LiveSegment>,
        makingSource: String?,
        targetSeconds: Int?,
    ): String = buildString {
        for (raw in parsed.header) {
            val line = if (targetSeconds != null && raw.startsWith(TARGET_DURATION)) "$TARGET_DURATION$targetSeconds" else raw
            // Twitch's own bookkeeping no longer fits what is listed; the numbers are written below.
            if (line.startsWith(AdFilter.MEDIA_SEQUENCE) || line.startsWith(AdFilter.DISC_SEQUENCE) || line.startsWith("#EXT-X-TWITCH-")) continue
            append(line).append('\n')
        }
        val first = given.firstOrNull()
        appendHeader(
            // Empty: the number its first segment will have (it goes up as ads are added, so the playlist changes).
            first?.number ?: (parsed.mediaSequence + parsed.segments.size),
            if (first == null) parsed.discontinuitySequence else first.discontinuities - (if (first.discontinuity) 1 else 0),
        )
        var map: String? = null
        fun segment(s: LiveSegment, discontinuity: Boolean, timeMs: Long?) {
            if (discontinuity) append(AdFilter.DISCONTINUITY).append('\n')
            if (s.map != null && s.map != map) append(s.map).append('\n')
            map = s.map
            if (timeMs != null) append(AdFilter.PROGRAM_DATE_TIME).append(Instant.ofEpochMilli(timeMs)).append('\n')
            append("#EXTINF:%.3f,live".format(Locale.ROOT, s.durationSeconds)).append('\n').append(s.uri).append('\n')
        }
        for (e in given) {
            if (e.pulse) append(AdFilter.GAP).append('\n')
            segment(if (e.pulse) e.segment.copy(durationSeconds = PULSE_LENGTH_MS / 1_000.0) else e.segment, e.discontinuity, e.timeMs)
        }
        making.forEachIndexed { i, s -> segment(s, i == 0 && makingSource != given.lastOrNull()?.source, timeMs = null) }
    }

    private fun StringBuilder.appendHeader(mediaSequence: Long, discontinuitySequence: Long) {
        append(AdFilter.MEDIA_SEQUENCE).append(mediaSequence).append('\n')
        if (discontinuitySequence != 0L) append(AdFilter.DISC_SEQUENCE).append(discontinuitySequence).append('\n')
    }

    // ---- Which moment a segment holds ----------------------------------------------------------------------------

    /** How long after the end of [last] [s] starts (negative: before it); null when nothing tells. */
    private fun gapMs(s: LiveSegment, last: Entry): Long? {
        val number = s.liveNumber
        val lastNumber = last.segment.liveNumber
        if (number != null && lastNumber != null) return (number - lastNumber - 1) * maxOf(last.segment.durationMs, 1_000L)
        val end = last.segment.startMs?.plus(last.segment.durationMs) ?: return null
        return s.startMs?.minus(end)
    }

    private fun isSame(s: LiveSegment, given: Entry): Boolean {
        val number = s.liveNumber
        val other = given.segment.liveNumber
        if (number != null && other != null) return number == other
        return abs((s.startMs ?: return false) - (given.segment.startMs ?: return false)) < given.segment.durationMs / 2
    }

    /** What the times of [segments] need added to be on the [clock]; 0 when it knows none of them. */
    private fun clockDifference(segments: List<LiveSegment>): Long {
        for (s in segments.asReversed()) {
            val time = s.liveNumber?.let { clock[it] } ?: continue
            return time - (s.startMs ?: continue)
        }
        return 0L
    }

    private fun remember(track: Track) {
        for (e in track.given) if (!e.pulse && e.segment.liveNumber != null && e.timeMs != null) clock.putIfAbsent(e.segment.liveNumber, e.timeMs)
        while (clock.size > CLOCK_SIZE) clock.pollFirstEntry()
    }

    /** Live numbers that mean another time than before: another broadcast (it was restarted). Nothing kept fits it. */
    private fun checkClock(live: List<LiveSegment>) {
        if (abs(clockDifference(live)) <= CLOCK_LIMIT_MS) return
        clock.clear()
        tracks.values.forEach { it.given = emptyList() }
    }

    companion object {
        private const val MAIN = ""
        /** The segments listed while splicing: about what Twitch lists. */
        const val WINDOW = 15
        /** A hole up to this long is played over; a longer one starts the player over at the live edge. */
        const val MAX_SKIP_MS = 4_500L
        /** How far the numbers jump then: past the low-latency segments the player may have had already. */
        const val JUMP = 10L
        /** A copy further behind the last segment given than this isn't about to catch up. */
        const val COPY_LAG_MS = 8_000L
        /**
         * A playlist nothing was added to for this long gets a tiny empty segment. Media3 takes a playlist that doesn't
         * change for 3.5 times its longest segment (7 s at Twitch) for broken and stops with an error.
         */
        const val PULSE_MS = 3_000L
        const val PULSE_LENGTH_MS = 20L
        /** A stream's first playlist with fewer of its own segments than this starts on the copy. */
        const val MIN_START = 3
        /** The segments of the stream's recording to start on (10 s each; the next comes 14 s after the last one's end). */
        const val RECORDING_START = 2
        /** Its end this far (s) behind the stream's: the next segment comes soon enough to start on the newest alone. */
        private val RECORDING_DUE_SOON = 9.0..30.0
        /** A recording that hasn't grown for this long isn't about to. */
        const val RECORDING_LATE_MS = 25_000L
        /** This many of the stream's own segments after its ads: back to it from the recording. */
        const val BACK_FROM_RECORDING = 3
        private const val TARGET_DURATION = "#EXT-X-TARGETDURATION:"
        private const val EMPTY_TARGET_SECONDS = 2
        /** Half its segments' length, to hear of new ones and of the stream being back in time. */
        private const val RECORDING_TARGET_SECONDS = 5
        /** [PULSE_MS] with that target duration, and segments that come every 10 s. */
        private const val RECORDING_PULSE_MS = 13_000L
        private const val CLOCK_SIZE = 64
        private const val MAX_TRACKS = 12
        private const val CLOCK_LIMIT_MS = 60_000L
        private const val MAX_GUESS_SECONDS = 6.0
    }
}
