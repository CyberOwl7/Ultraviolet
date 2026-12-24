package app.ultraviolet.twitch

import java.time.Instant
import kotlin.math.roundToLong

/**
 * A live broadcast as Twitch serves it: 2 s segments numbered from the start of the broadcast, and [Session]s (one per
 * token) whose playlists get ads stitched in. The playlists have the shape recorded from Twitch in the fall of 2026:
 * the ad announced behind the prefetch lines, ad segments pushing the live ones out, the window frozen on the ad
 * block for a while after the break, a time that no longer agrees with other sessions' afterwards.
 *
 * All times in ms; live segment n is on air from [SEGMENT_MS] * n on.
 */
class FakeBroadcast(private val epoch: Instant = Instant.parse("2026-12-01T20:00:00Z")) {
    /**
     * Ads in place of the stream from live segment [firstLive] on, each of [adsMs]. [resumeEarly]: the stream comes back
     * with the live segment under way at the ads' end rather than the one after it. [heldMs]: how long the ad block stays
     * at the front of the playlist after it. [numbersSkipped]: by how much the numbers jump at the end.
     */
    class Break(val firstLive: Long, val adsMs: List<Long>, val resumeEarly: Boolean, val heldMs: Long = 30_000, val numbersSkipped: Int = 0) {
        val totalMs: Long get() = adsMs.sum()
        val resumesAt: Long = (firstLive * SEGMENT_MS + adsMs.sum()).let { end -> if (resumeEarly) end / SEGMENT_MS else (end + SEGMENT_MS - 1) / SEGMENT_MS }
    }

    /** [liveNumber] null: an ad's segment. [dated]: its PROGRAM-DATE-TIME (ms on the broadcast's clock). */
    private class Item(val number: Long, val liveNumber: Long?, val dated: Long, val durationMs: Long, val uri: String, val first: Boolean, val brk: Break?) {
        /** Listed once finished (live ones on air at their real time, ads at the time they are dated). */
        val listedFrom: Long get() = (liveNumber?.let { it * SEGMENT_MS } ?: dated) + durationMs + DELAY_MS
    }

    /** The playlist one token gets. Without [withLiveNumbers] it lacks Twitch's live numbers (times only). */
    inner class Session(
        val name: String,
        private val breaks: List<Break> = emptyList(),
        private val datedOff: Long = 0,
        private val firstNumber: Long = 0,
        private val withLiveNumbers: Boolean = true,
        private val fmp4: Boolean = false,
        until: Long = 600,
    ) {
        private val items: List<Item> = buildList {
            var number = firstNumber
            var off = datedOff
            var live = 0L
            val left = breaks.sortedBy { it.firstLive }.toMutableList()
            var first = false
            while (live < until) {
                val brk = left.firstOrNull()?.takeIf { it.firstLive <= live }
                if (brk == null) {
                    add(Item(number++, live, live * SEGMENT_MS + off, SEGMENT_MS, "https://cdn.example/$name/live-$live.ts", first, null))
                    first = false
                    live++
                    continue
                }
                left.removeAt(0)
                var at = live * SEGMENT_MS + off
                brk.adsMs.forEachIndexed { ad, length ->
                    var rest = length
                    while (rest > 0) {
                        val d = minOf(rest, SEGMENT_MS)
                        add(Item(number++, null, at, d, "https://cdn.example/$name/ad-$ad-$rest.ts", rest == length, brk))
                        at += d
                        rest -= d
                    }
                }
                live = brk.resumesAt
                // The first live segment is dated the end of the ads.
                off = at - live * SEGMENT_MS
                number += brk.numbersSkipped
                first = true
            }
        }

        fun playlist(now: Long): String {
            val listed = items.takeWhile { it.listedFrom <= now }
            val lastAd = listed.indexOfLast { it.liveNumber == null }
            val brk = listed.getOrNull(lastAd)?.brk
            val blockStart = if (brk == null) -1 else listed.indexOfFirst { it.brk === brk }
            // During the break, and a while after it, the window doesn't move past the ad block's start.
            val held = brk != null && (listed.size - 1 == lastAd || now < listed[lastAd].listedFrom + brk.heldMs)
            val newest = maxOf(0, listed.size - WINDOW)
            val from = if (held) minOf(blockStart, newest) else maxOf(lastAd + 1, newest)
            val window = listed.subList(from, listed.size)
            val next = items.drop(listed.size).take(3)
            return buildString {
                append("#EXTM3U\n#EXT-X-VERSION:3\n#EXT-X-TARGETDURATION:6\n")
                append("#EXT-X-MEDIA-SEQUENCE:${window.firstOrNull()?.number ?: firstNumber}\n")
                var numbered = window.firstOrNull()?.liveNumber != null
                if (numbered && withLiveNumbers) append("#EXT-X-TWITCH-LIVE-SEQUENCE:${window.first().liveNumber}\n")
                append("#EXT-X-TWITCH-ELAPSED-SECS:${(window.firstNotNullOfOrNull { it.liveNumber } ?: 0) * SEGMENT_MS / 1000}.000\n")
                window.lastOrNull { it.liveNumber != null }?.let { append("#EXT-X-TWITCH-TOTAL-SECS:${(it.liveNumber!! + 1) * SEGMENT_MS / 1000}.000\n") }
                if (window.any { it.brk != null }) for (b in window.mapNotNull { it.brk }.distinct()) append(ranges(b))
                window.forEachIndexed { i, item ->
                    if (item.first) append("#EXT-X-DISCONTINUITY\n")
                    if (item.liveNumber == null) numbered = false
                    if (item.liveNumber != null && !numbered) {
                        numbered = true
                        if (withLiveNumbers) append("#EXT-X-TWITCH-LIVE-SEQUENCE:${item.liveNumber}\n")
                    }
                    if (fmp4 && (i == 0 || item.first)) append("#EXT-X-MAP:URI=\"https://cdn.example/$name/${if (item.liveNumber == null) "ad" else "live"}-init.mp4\"\n")
                    append("#EXT-X-PROGRAM-DATE-TIME:${epoch.plusMillis(item.dated)}\n")
                    append("#EXTINF:%.3f,%s\n%s\n".format(java.util.Locale.ROOT, item.durationMs / 1000.0, if (item.liveNumber == null) "Amazon|123" else "live", item.uri))
                }
                if (window.lastOrNull()?.liveNumber == null) return@buildString
                val making = next.takeWhile { it.liveNumber != null }.take(2)
                making.forEach { append("#EXT-X-TWITCH-PREFETCH:${it.uri}\n") }
                val ad = next.getOrNull(making.size)?.takeIf { it.liveNumber == null } ?: return@buildString
                append(ranges(ad.brk!!))
                append("#EXT-X-DISCONTINUITY\n")
                if (fmp4) append("#EXT-X-MAP:URI=\"https://cdn.example/$name/ad-init.mp4\"\n")
                append("#EXT-X-TWITCH-PREFETCH:${ad.uri}\n")
            }
        }

        private fun ranges(b: Break): String {
            var at = items.first { it.brk === b }.dated
            return b.adsMs.withIndex().joinToString("") { (i, length) ->
                // An ad's range runs a little past its last segment.
                ("#EXT-X-DATERANGE:ID=\"stitched-ad-${b.firstLive}-$i\",CLASS=\"twitch-stitched-ad\",START-DATE=\"${epoch.plusMillis(at)}\"," +
                    "DURATION=${(length + 200) / 1000.0},X-TV-TWITCH-AD-ROLL-TYPE=\"${if (b.firstLive == 0L) "PREROLL" else "MIDROLL"}\"\n").also { at += length }
            }
        }
    }

    /** The broadcast's recording: 10 s segments (five live ones each), listed [delayMs] after their end. */
    fun recording(now: Long, delayMs: Long = 4_000): String {
        val count = ((now - delayMs) / RECORDED_MS).coerceAtLeast(0)
        return "#EXTM3U\n#EXT-X-VERSION:3\n#EXT-X-TARGETDURATION:10\n#EXT-X-PLAYLIST-TYPE:EVENT\n#EXT-X-MEDIA-SEQUENCE:0\n" +
            "#EXT-X-TWITCH-ELAPSED-SECS:0.000\n#EXT-X-TWITCH-TOTAL-SECS:${count * RECORDED_MS / 1000}.000\n" +
            (0 until count).joinToString("") { "#EXTINF:10.000,\n$it.ts\n" }
    }

    companion object {
        const val SEGMENT_MS = 2_000L
        const val RECORDED_MS = 10_000L
        /** A segment is listed this long after its end. */
        const val DELAY_MS = 400L
        const val WINDOW = 14

        /** Which live segment [uri] is; null for an ad's. */
        fun liveNumber(uri: String): Long? = Regex("""/live-(\d+)\.ts""").find(uri)?.groupValues?.get(1)?.toLong()

        fun seconds(vararg s: Double): List<Long> = s.map { (it * 1000).roundToLong() }
    }
}
