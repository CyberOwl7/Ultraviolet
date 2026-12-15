package app.ultraviolet.twitch.playback

import java.util.Locale

/**
 * Twitch's low-latency extension: a live media playlist ends with up to two `#EXT-X-TWITCH-PREFETCH:<url>` lines,
 * the segments that are being produced right now. Twitch's servers already answer requests for them and send the
 * data as it is made. Standard HLS players ignore the tag and so stay one or two segments (2-4 s) further behind.
 *
 * [addPrefetchSegments] turns them into ordinary segments (as Streamlink's `--twitch-low-latency` does), with the
 * duration of the newest real segment; the next playlist refresh brings the real ones with their exact durations.
 * The playlist is left alone around ads and discontinuities, where a guessed segment could be wrong.
 */
object LowLatencyPlaylist {
    private const val PREFETCH = "#EXT-X-TWITCH-PREFETCH:"

    /** The broadcaster has Twitch's low latency on: the media playlist lists prefetch segments. */
    fun hasPrefetch(mediaPlaylist: String): Boolean = PREFETCH in mediaPlaylist

    fun addPrefetchSegments(playlist: String): String {
        // A break that is over leaves its DATERANGE in the playlist for a while: only an ad still to come counts.
        if (PREFETCH !in playlist || "#EXT-X-ENDLIST" in playlist || AdFilter.adUpcomingOrOngoing(playlist)) return playlist
        val lines = playlist.lines()
        var lastDuration: Double? = null
        var lastTitleIsLive = true
        var lastTag: String? = null
        for (raw in lines) {
            val line = raw.trim()
            if (line.isEmpty()) continue
            if (line.startsWith("#EXTINF:")) {
                lastDuration = line.substringAfter(':').substringBefore(',').trim().toDoubleOrNull()
                lastTitleIsLive = line.substringAfter(',', "").trim().let { it.isEmpty() || it.startsWith("live", ignoreCase = true) }
            }
            if (line.startsWith("#") && !line.startsWith(PREFETCH)) lastTag = line
        }
        val duration = lastDuration?.takeIf { it > 0 && it <= MAX_GUESS_SECONDS } ?: return playlist
        // An ad (or anything else that isn't the live stream) just before the prefetch: its next segment may be too.
        if (!lastTitleIsLive || lastTag == "#EXT-X-DISCONTINUITY") return playlist
        val extinf = "#EXTINF:%.3f,live".format(Locale.ROOT, duration)
        return buildString {
            for (raw in lines) {
                val line = raw.trim()
                if (line.startsWith(PREFETCH)) {
                    val uri = line.substringAfter(PREFETCH).trim()
                    if (uri.isEmpty()) continue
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
        val longest = EXTINF.findAll(playlist).mapNotNull { it.groupValues[1].toDoubleOrNull() }.maxOrNull() ?: return playlist
        // Rounded to the nearest second (the spec's rule): 2.002 s segments stay at 2.
        val actual = Math.round(longest).toInt().coerceAtLeast(1)
        if (actual >= declaredSeconds) return playlist
        return playlist.replaceRange(declared.range, "#EXT-X-TARGETDURATION:$actual")
    }

    private val TARGET_DURATION = Regex("""(?m)^#EXT-X-TARGETDURATION:(\d+)[ \t]*$""")
    private val EXTINF = Regex("""(?m)^#EXTINF:([0-9.]+)""")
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
 * Restricting the master playlist is what makes the player load only the small one.
 */
object VariantFilter {

    fun restrict(master: String, restriction: VariantRestriction, baseUrl: String? = null): String {
        if (restriction == VariantRestriction.None || "#EXT-X-STREAM-INF" !in master) return master
        val variants = MasterPlaylist.parse(master, baseUrl)
        val keep = when (restriction) {
            VariantRestriction.AudioOnly -> variants.firstOrNull { it.audioOnly }
            // H.264 first at the same height: the only quality left must play on any phone.
            VariantRestriction.LowestVideo -> variants.filterNot { it.audioOnly }
                .minWithOrNull(compareBy({ it.height }, { it.videoCodec == VideoCodec.H265 || it.videoCodec == VideoCodec.AV1 }, { it.bandwidth }))
            VariantRestriction.None -> null
        } ?: return master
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
                        drop += pendingStreamInf!!
                        drop += i
                    }
                    pendingStreamInf = null
                }
            }
        }
        // Renditions of the dropped variants' groups go too.
        lines.forEachIndexed { i, raw ->
            val line = raw.trim()
            if (line.startsWith("#EXT-X-MEDIA:") && hlsAttributes(line)["TYPE"] == "VIDEO" && hlsAttributes(line)["GROUP-ID"] != keptGroup) {
                drop += i
            }
        }
        return lines.filterIndexed { i, _ -> i !in drop }.joinToString("\n")
    }

}
