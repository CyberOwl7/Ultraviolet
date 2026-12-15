package app.ultraviolet.twitch.playback

/**
 * Keeps a live media playlist from ending before a segment the player was already given.
 *
 * Media3 asks for the segment after the last one it loaded by number, and fails outright (IndexOutOfBoundsException
 * "index (n+1) must be less than size (n)", the same on every retry) when the playlist ends two or more numbers
 * earlier. Ours can: an ad break starts right after Twitch's prefetch segments were handed out as ordinary ones
 * (LowLatencyPlaylist), and the next playlist has ads in those slots, which AdFilter leaves out at the tail; or a
 * slot filled from the backup is cut again. Each segment number keeps its meaning across refreshes (AdFilter's
 * rule), so the segments handed out last time can be listed again, exactly as they were, after the new end.
 */
class PlaylistTail(
    private val maxPlaylists: Int = 8,
    /** Enough for a whole Twitch window, so a cut of any length still leaves a contiguous run to put back. */
    private val maxSegments: Int = 32,
    /** When a playlist first ends early (not again on each refresh while it stays short): what was put back. */
    private val onHeld: (Held) -> Unit = {},
) {
    /** [first]..[last]: the segment numbers listed again after a playlist that ended at [first] - 1. */
    data class Held(val url: String, val first: Long, val last: Long)

    private class Entry(val sequence: Long, val lines: List<String>)

    /** Playlists whose last refresh had segments put back. */
    private val holding = mutableSetOf<String>()

    private val tails = object : LinkedHashMap<String, List<Entry>>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, List<Entry>>?) =
            (size > maxPlaylists).also { if (it && eldest != null) holding -= eldest.key }
    }

    /** [playlist] (before tightenTargetDuration, so that covers them), with the segments it lost at its end since the last one put back. */
    @Synchronized
    fun hold(url: String, playlist: String): String {
        // A media playlist with every segment cut (late in an ad break) still gets them put back.
        if ("#EXTM3U" !in playlist || "#EXT-X-STREAM-INF" in playlist || "#EXT-X-ENDLIST" in playlist) return playlist
        val lines = playlist.lines()
        val mediaSequence = lines.firstOrNull { it.trim().startsWith(MEDIA_SEQUENCE) }
            ?.substringAfter(':')?.trim()?.toLongOrNull() ?: 0L
        val (entries, lastUri) = segments(lines, mediaSequence)
        val next = mediaSequence + entries.size
        val stored = tails[url].orEmpty()
        val lost = stored.filter { it.sequence >= next }.let { lost ->
            // The segment before them now comes from the other source (main or backup) than when they were listed:
            // the boundary between them flips, so does the first one's DISCONTINUITY.
            val before = stored.firstOrNull { it.sequence == next - 1 }?.lines?.last()
            val first = lost.firstOrNull()
            if (first == null || before == null || entries.isEmpty() || before == entries.last().lines.last()) {
                lost
            } else {
                val lines = if (DISCONTINUITY in first.lines) first.lines - DISCONTINUITY else listOf(DISCONTINUITY) + first.lines
                listOf(Entry(first.sequence, lines)) + lost.drop(1)
            }
        }
        val contiguous = lost.withIndex().all { (i, e) -> e.sequence == next + i }
        val out = if (lost.isEmpty() || !contiguous) {
            playlist
        } else {
            val at = if (lastUri >= 0) lastUri + 1 else lines.indexOfLast { it.isNotBlank() } + 1
            (lines.subList(0, at) + lost.flatMap { it.lines } + lines.subList(at, lines.size)).joinToString("\n")
        }
        tails[url] = (entries + if (out === playlist) emptyList() else lost).takeLast(maxSegments)
        if (out === playlist) {
            holding -= url
        } else if (holding.add(url)) {
            onHeld(Held(url, lost.first().sequence, lost.last().sequence))
        }
        return out
    }

    @Synchronized
    fun clear() {
        tails.clear()
        holding.clear()
    }

    /** Each segment's own lines (its tags and URI) and the index of the last URI line (-1 if none). */
    private fun segments(lines: List<String>, mediaSequence: Long): Pair<List<Entry>, Int> {
        val entries = mutableListOf<Entry>()
        val pending = mutableListOf<String>()
        var lastUri = -1
        lines.forEachIndexed { i, raw ->
            val line = raw.trim()
            when {
                line.isEmpty() -> Unit
                !line.startsWith("#") -> {
                    entries += Entry(mediaSequence + entries.size, pending + line)
                    pending.clear()
                    lastUri = i
                }
                line == DISCONTINUITY || SEGMENT_TAGS.any { line.startsWith(it) } -> pending += line
            }
        }
        return entries to lastUri
    }

    private companion object {
        const val MEDIA_SEQUENCE = "#EXT-X-MEDIA-SEQUENCE:"
        const val DISCONTINUITY = "#EXT-X-DISCONTINUITY"
        val SEGMENT_TAGS = listOf("#EXTINF", "#EXT-X-PROGRAM-DATE-TIME", "#EXT-X-BYTERANGE", "#EXT-X-GAP", "#EXT-X-BITRATE")
    }
}
