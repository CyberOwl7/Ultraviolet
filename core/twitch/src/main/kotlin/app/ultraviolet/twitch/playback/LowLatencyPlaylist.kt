package app.ultraviolet.twitch.playback

import java.util.Locale

/**
 * Twitch's low-latency extension: a live media playlist ends with up to two `#EXT-X-TWITCH-PREFETCH:<url>` lines,
 * the segments that are being produced right now. Twitch's servers already answer requests for them and send the
 * data as it is made. Standard HLS players ignore the tag and so stay one or two segments (2-4 s) further behind.
 *
 * [addPrefetchSegments] turns them into ordinary segments (as Streamlink's `--twitch-low-latency` does), with the
 * duration of the newest real segment; the next playlist refresh brings the real ones with their exact durations.
 * Just before an ad break Twitch lists the ad's first segment there too: those lines are left out (AdFilter.livePrefetch).
 */
object LowLatencyPlaylist {
    private const val PREFETCH = "#EXT-X-TWITCH-PREFETCH:"

    /** The broadcaster has Twitch's low latency on: the media playlist lists prefetch segments. */
    fun hasPrefetch(mediaPlaylist: String): Boolean = PREFETCH in mediaPlaylist

    fun addPrefetchSegments(playlist: String): String {
        if (PREFETCH !in playlist || "#EXT-X-ENDLIST" in playlist) return playlist
        val live = AdFilter.livePrefetch(playlist).size
        val duration = segmentSeconds(playlist).lastOrNull()?.takeIf { it > 0 && it <= MAX_GUESS_SECONDS }
        if (live == 0 || duration == null) return playlist
        val extinf = "#EXTINF:%.3f,live".format(Locale.ROOT, duration)
        var added = 0
        return buildString {
            for (raw in playlist.lineSequence()) {
                val line = raw.trim()
                if (line.startsWith(PREFETCH)) {
                    val uri = line.substringAfter(PREFETCH).trim()
                    if (uri.isEmpty() || added++ >= live) continue
                    append(extinf).append('\n').append(uri).append('\n')
                } else if (line.isNotEmpty()) {
                    append(line).append('\n')
                }
            }
        }
    }

    /**
     * Twitch declares `#EXT-X-TARGETDURATION:6` although its segments are 2 s long. HLS players reload a live
     * playlist only once per target duration, so the player learns of new segments up to 6 s late and has to stay
     * that much further behind live (that alone made 9-11 s of latency). This sets it to the longest segment
     * actually in the playlist, rounded up, as the HLS spec defines it; it only ever lowers the declared value.
     */
    fun tightenTargetDuration(playlist: String): String {
        val declared = TARGET_DURATION.find(playlist) ?: return playlist
        val declaredSeconds = declared.groupValues[1].toIntOrNull() ?: return playlist
        val longest = segmentSeconds(playlist).maxOrNull() ?: return playlist
        // Rounded to the nearest second (the spec's rule): 2.002 s segments stay at 2.
        val actual = Math.round(longest).toInt().coerceAtLeast(1)
        if (actual >= declaredSeconds) return playlist
        return playlist.replaceRange(declared.range, "#EXT-X-TARGETDURATION:$actual")
    }

    /**
     * Says in a [master] playlist what Twitch's leave out: every segment starts with a keyframe. Without it a player that
     * changes quality loads the segment before the change once more in the new one, and can't change at all once that plays.
     */
    fun markIndependentSegments(master: String): String =
        if (INDEPENDENT in master || !master.startsWith("#EXTM3U")) master else master.replaceFirst("#EXTM3U", "#EXTM3U\n$INDEPENDENT")

    private const val INDEPENDENT = "#EXT-X-INDEPENDENT-SEGMENTS"
    private val TARGET_DURATION = Regex("""(?m)^#EXT-X-TARGETDURATION:(\d+)[ \t]*$""")
    private const val MAX_GUESS_SECONDS = 6.0
}

/** Which of a stream's qualities the player may pick from. */
enum class VariantRestriction {
    /** All of them (the player adapts, or the user picks one). */
    None,
    /** Only Twitch's audio-only rendition: a fraction of the data, no video at all. */
    AudioOnly,
    /** Only the lowest video quality (usually 160p): the least data that still is a normal video stream. */
    LowestVideo,
}

/**
 * Removes qualities from a master playlist. Turning off video in the player isn't enough to save data: an HLS
 * player without a video selection keeps loading the first variant listed, which on Twitch is the best quality.
 * Restricting the master playlist is what makes the player load only the sound. The lowest quality for lurking needs no such
 * thing: the player's track selection keeps to it, and can change back without a reload.
 */
object VariantFilter {

    fun restrict(master: String, restriction: VariantRestriction, baseUrl: String? = null): String {
        if (restriction != VariantRestriction.AudioOnly || "#EXT-X-STREAM-INF" !in master) return master
        val variants = MasterPlaylist.parse(master, baseUrl)
        val keep = variants.firstOrNull { it.audioOnly } ?: return master
        val keepIndex = variants.indexOf(keep)

        // Pass 1: which variant line belongs to which entry, and which video group the kept one uses.
        val lines = master.lines()
        var index = -1
        var pendingStreamInf: Int? = null
        val drop = mutableSetOf<Int>()
        var keptGroup: String? = null
        lines.forEachIndexed { i, raw ->
            val line = raw.trim()
            when {
                line.startsWith("#EXT-X-STREAM-INF:") -> {
                    index++
                    pendingStreamInf = i
                    if (index == keepIndex) keptGroup = hlsAttributes(line)["VIDEO"]
                }
                line.isNotEmpty() && !line.startsWith("#") && pendingStreamInf != null -> {
                    if (index != keepIndex) {
                        drop += pendingStreamInf
                        drop += i
                    }
                    pendingStreamInf = null
                }
            }
        }
        // Renditions of the dropped variants' groups go too.
        lines.forEachIndexed { i, raw ->
            val line = raw.trim()
            if (line.startsWith("#EXT-X-MEDIA:")) {
                val a = hlsAttributes(line)
                if (a["TYPE"] == "VIDEO" && a["GROUP-ID"] != keptGroup) drop += i
            }
        }
        return lines.filterIndexed { i, _ -> i !in drop }.joinToString("\n")
    }

}
