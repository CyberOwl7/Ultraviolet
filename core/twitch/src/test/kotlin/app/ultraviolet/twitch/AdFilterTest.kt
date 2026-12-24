package app.ultraviolet.twitch

import app.ultraviolet.twitch.playback.AdFilter
import app.ultraviolet.twitch.playback.LowLatencyPlaylist
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class AdFilterTest {
    private val now = Instant.parse("2026-11-23T10:00:15Z")

    /** "L" = live, "A" = ad ("a" = ad titled "live", only known from the date range), "|" prefix = discontinuity. */
    private fun playlist(seq: Int, vararg segs: String, adRange: Boolean = true) = buildString {
        append("#EXTM3U\n#EXT-X-VERSION:3\n#EXT-X-TARGETDURATION:6\n#EXT-X-MEDIA-SEQUENCE:$seq\n")
        append("#EXT-X-TWITCH-ELAPSED-SECS:100.0\n")
        val base = Instant.parse("2026-11-23T10:00:00Z")
        val firstAd = segs.indexOfFirst { it.trimStart('|').first().lowercaseChar() == 'a' }
        if (adRange && firstAd >= 0) {
            val start = base.plusSeconds(firstAd * 2L)
            val pod = segs.drop(firstAd).takeWhile { it.trimStart('|').first().lowercaseChar() == 'a' }.size * 2
            append("#EXT-X-DATERANGE:ID=\"stitched-ad-1-30\",CLASS=\"twitch-stitched-ad\",START-DATE=\"$start\",DURATION=$pod.000,X-TV-TWITCH-AD-ROLL-TYPE=\"MIDROLL\"\n")
        }
        segs.forEachIndexed { i, s ->
            val kind = s.trimStart('|')
            if (s.startsWith("|")) append("#EXT-X-DISCONTINUITY\n")
            append("#EXT-X-PROGRAM-DATE-TIME:${base.plusSeconds(i * 2L)}\n")
            append("#EXTINF:2.000,${if (kind.startsWith("A")) "Amazon|123" else "live"}\n")
            append("https://cdn.example/$kind.ts\n")
        }
        append("#EXT-X-TWITCH-PREFETCH:https://cdn.example/next.ts\n")
    }

    @Test
    fun `finds the ads by title and by date range`() {
        val none = AdFilter.scan(playlist(0, "L1", "L2", "L3", adRange = false), now)
        assertFalse(none.isAdBreak || none.adSignalled || none.adAhead)
        assertEquals(3, none.liveSegments)
        val scan = AdFilter.scan(playlist(10, "L1", "L2", "L3", "|A1", "A2"), now)
        assertEquals(2, scan.adSegments)
        assertEquals("MIDROLL", scan.rollType)
        assertEquals(Instant.parse("2026-11-23T10:00:10Z"), scan.adBreakEndsAt)
        assertEquals(2, AdFilter.scan(playlist(5, "L1", "L2", "|a1", "a2"), now).adSegments)
        assertFalse(AdFilter.scan("#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=1\nhttps://x/720p.m3u8\n").isAdBreak)
    }

    @Test
    fun `the stream is back once live segments follow the ads that are still listed`() {
        assertFalse(AdFilter.scan(playlist(0, "L1", "|A1", "A2"), now).backToLive)
        assertFalse(AdFilter.scan(playlist(0, "A1", "A2", "|L2"), now).backToLive)
        assertTrue(AdFilter.scan(playlist(0, "A1", "A2", "|L2", "L3"), now).backToLive)
        assertFalse(AdFilter.scan(playlist(0, "A1", "A2", "|L2", "L3", "|A3"), now).backToLive)
        assertTrue(AdFilter.scan(playlist(0, "L1", "L2", adRange = false), now).backToLive)
    }

    @Test
    fun `the first live segment after an ad isn't the ad, though the ad's range runs into it`() {
        val p = playlist(0, "A1", "A2", "|L2", "L3").replace("DURATION=4.000", "DURATION=4.900")
        assertEquals(2, AdFilter.scan(p, now).adSegments)
        // Covered for more than half: it is one.
        assertEquals(3, AdFilter.scan(p.replace("DURATION=4.900", "DURATION=5.100"), now).adSegments)
    }

    @Test
    fun `live segments carry their number in the broadcast, whether the ads come before or after`() {
        fun numbers(text: String) = AdFilter.liveWindow(text, "https://cdn.example/m.m3u8").segments.map { it.liveNumber }
        val tag = "#EXT-X-TWITCH-LIVE-SEQUENCE:500\n"
        val live = playlist(0, "L1", "L2", "|A1", "|L3", "L4").replaceFirst("#EXT-X-TWITCH-ELAPSED", tag + "#EXT-X-TWITCH-ELAPSED")
        // How much of the stream the ads cover isn't known without a new number.
        assertEquals(listOf(500L, 501L, null, null), numbers(live))
        val again = live.replace("#EXT-X-PROGRAM-DATE-TIME:2026-11-23T10:00:06Z", "#EXT-X-TWITCH-LIVE-SEQUENCE:510\n#EXT-X-PROGRAM-DATE-TIME:2026-11-23T10:00:06Z")
        assertEquals(listOf(500L, 501L, 510L, 511L), numbers(again))
        // In the header with the ads first, it is the number of the first live segment.
        assertEquals(listOf(500L, 501L), numbers(playlist(0, "A1", "A2", "|L3", "L4").replaceFirst("#EXT-X-TWITCH-ELAPSED", tag + "#EXT-X-TWITCH-ELAPSED")))
    }

    @Test
    fun `the live window of a copy has absolute addresses, times and its init segment`() {
        val p = playlist(0, "L1", "|A1", "|L2").replace("https://cdn.example/", "")
            .replaceFirst("#EXT-X-PROGRAM-DATE-TIME", "#EXT-X-MAP:URI=\"init.mp4\"\n#EXT-X-PROGRAM-DATE-TIME")
        val window = AdFilter.liveWindow(p, "https://cdn.example/v/m.m3u8")
        assertEquals(listOf("https://cdn.example/v/L1.ts", "https://cdn.example/v/L2.ts"), window.segments.map { it.uri })
        assertEquals(Instant.parse("2026-11-23T10:00:04Z").toEpochMilli(), window.segments[1].startMs)
        assertEquals("#EXT-X-MAP:URI=\"https://cdn.example/v/init.mp4\"", window.segments[0].map)
        assertEquals(listOf("https://cdn.example/v/next.ts"), window.prefetch)
    }

    @Test
    fun `an announced ad's own low-latency line isn't the stream's`() {
        val stream = "#EXT-X-TWITCH-PREFETCH:https://cdn.example/next.ts\n"
        val announced = playlist(0, "L1", "L2", adRange = false) +
            "#EXT-X-DATERANGE:ID=\"stitched-ad-9\",CLASS=\"twitch-stitched-ad\",START-DATE=\"2026-11-23T10:00:06Z\",DURATION=30\n" +
            "#EXT-X-DISCONTINUITY\n#EXT-X-TWITCH-PREFETCH:https://cdn.example/ad.ts\n"
        assertTrue(stream in announced)
        assertEquals(listOf("https://cdn.example/next.ts"), AdFilter.livePrefetch(announced))
        val out = LowLatencyPlaylist.addPrefetchSegments(announced)
        assertTrue(out.contains("#EXTINF:2.000,live\nhttps://cdn.example/next.ts"))
        assertFalse(out.contains("ad.ts"))
        // Announced in the header, for the moment the line holds.
        assertEquals(emptyList<String>(), AdFilter.livePrefetch(playlist(0, "L1", "L2", adRange = false).replace(
            "#EXT-X-TWITCH-ELAPSED-SECS:100.0\n",
            "#EXT-X-DATERANGE:ID=\"stitched-ad-9\",CLASS=\"twitch-stitched-ad\",START-DATE=\"2026-11-23T10:00:04Z\",DURATION=30\n",
        )))
    }

    @Test
    fun `reports an early stitched signal and its roll type`() {
        // A DATERANGE announcing stitched ads before any ad segment is in the playlist:
        val early = playlist(10, "L1", "L2", adRange = false).replace(
            "#EXT-X-TWITCH-ELAPSED-SECS:100.0\n",
            "#EXT-X-TWITCH-ELAPSED-SECS:100.0\n#EXT-X-DATERANGE:ID=\"stitched-ad-9\",CLASS=\"twitch-stitched-ad\",START-DATE=\"2026-11-23T10:01:00Z\",X-TV-TWITCH-AD-ROLL-TYPE=\"PREROLL\"\n",
        )
        val e = AdFilter.scan(early, now)
        assertFalse(e.isAdBreak || e.backToLive)
        assertTrue(e.adSignalled && e.adAhead)
        assertEquals("PREROLL", e.rollType)
    }

    @Test
    fun `an ad still coming is told from a break that is over`() {
        assertTrue(AdFilter.adUpcomingOrOngoing(playlist(0, "L1", "|A1", "A2")))
        // The DATERANGE of a break that ended stays for a while: not an ad to come.
        assertFalse(AdFilter.adUpcomingOrOngoing(playlist(0, "|A1", "|L2", "L3")))
        assertFalse(AdFilter.adUpcomingOrOngoing(playlist(0, "L1", "L2", adRange = false)))
        val early = playlist(10, "L1", "L2", adRange = false).replace(
            "#EXT-X-TWITCH-ELAPSED-SECS:100.0\n",
            "#EXT-X-TWITCH-ELAPSED-SECS:100.0\n#EXT-X-DATERANGE:ID=\"stitched-ad-9\",CLASS=\"twitch-stitched-ad\",START-DATE=\"2026-11-23T10:01:00Z\",DURATION=30\n",
        )
        assertTrue(AdFilter.adUpcomingOrOngoing(early))
    }

    @Test
    fun `low latency keeps working after a break whose marker is still in the playlist`() {
        val after = playlist(0, "|A1", "|L2", "L3")
        val out = LowLatencyPlaylist.addPrefetchSegments(after)
        assertTrue(out.contains("#EXTINF:2.000,live\nhttps://cdn.example/next.ts"))
        val during = playlist(0, "L1", "L2", "|A1")
        assertSame(during, LowLatencyPlaylist.addPrefetchSegments(during))
    }
}

class AdFilterEdgeCasesTest {
    private val base = Instant.parse("2026-11-23T10:00:00Z")

    private fun playlist(titles: List<String>, dateRange: String? = null) = buildString {
        append("#EXTM3U\n#EXT-X-TARGETDURATION:6\n#EXT-X-MEDIA-SEQUENCE:10\n")
        dateRange?.let { append(it).append('\n') }
        titles.forEachIndexed { i, title ->
            append("#EXT-X-PROGRAM-DATE-TIME:${base.plusSeconds(i * 2L)}\n#EXTINF:2.000,$title\nhttps://cdn.example/s$i.ts\n")
        }
    }

    private fun uris(text: String) = AdFilter.liveWindow(text, "https://cdn.example/m.m3u8").segments.map { it.uri.substringAfterLast('/').removeSuffix(".ts") }

    @Test
    fun `an empty title among live ones is an ad, as in vaft`() {
        val p = playlist(listOf("live", "live", "", ""))
        assertEquals(2, AdFilter.scan(p, base).adSegments)
        assertEquals(listOf("s0", "s1"), uris(p))
    }

    @Test
    fun `a playlist without any titles is not cut`() {
        val p = playlist(listOf("", "", ""))
        assertEquals(0, AdFilter.scan(p, base).adSegments)
        assertEquals(3, uris(p).size)
    }

    @Test
    fun `an ad date range without an end announces the break but marks no live segment`() {
        val open = "#EXT-X-DATERANGE:ID=\"stitched-ad-7\",CLASS=\"twitch-stitched-ad\",START-DATE=\"${base.plusSeconds(2)}\"," +
            "X-TV-TWITCH-AD-ROLL-TYPE=\"MIDROLL\""
        val scan = AdFilter.scan(playlist(listOf("live", "live", "live", "live"), open), base)
        assertEquals(0, scan.adSegments)
        assertEquals(4, scan.liveSegments)
        assertTrue(scan.adSignalled)
        assertEquals("MIDROLL", scan.rollType)
        // The titles still decide.
        assertEquals(listOf("s0"), uris(playlist(listOf("live", "Amazon|1", "Amazon|2"), open)))
        // And low latency stays careful while it's there.
        assertTrue(AdFilter.adUpcomingOrOngoing(playlist(listOf("live", "live"), open)))
    }

    @Test
    fun `an ad date range with an END-DATE covers up to it`() {
        val range = "#EXT-X-DATERANGE:ID=\"stitched-ad-8\",CLASS=\"twitch-stitched-ad\",START-DATE=\"${base.plusSeconds(2)}\"," +
            "END-DATE=\"${base.plusSeconds(6)}\""
        val scan = AdFilter.scan(playlist(listOf("live", "live", "live", "live"), range), base)
        assertEquals(2, scan.adSegments)
        assertEquals(base.plusSeconds(6), scan.adBreakEndsAt)
    }
}
