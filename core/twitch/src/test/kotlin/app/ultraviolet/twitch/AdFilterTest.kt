package app.ultraviolet.twitch

import app.ultraviolet.twitch.playback.AdFilter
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

    private fun uris(text: String) = text.lines().filter { it.startsWith("https://cdn.example/") }.map { it.substringAfterLast('/').removeSuffix(".ts") }
    private fun mediaSeq(text: String) = text.lines().first { it.startsWith("#EXT-X-MEDIA-SEQUENCE:") }.substringAfter(':').toInt()

    @Test
    fun `leaves a playlist without ads untouched`() {
        val p = playlist(0, "L1", "L2", "L3", adRange = false)
        val scan = AdFilter.filter(p, remove = true, now = now)
        assertSame(p, scan.playlist)
        assertFalse(scan.isAdBreak)
        assertEquals(3, scan.liveSegments)
    }

    @Test
    fun `master playlists pass through`() {
        val master = "#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=1\nhttps://x/720p.m3u8\n"
        assertSame(master, AdFilter.filter(master, remove = true).playlist)
    }

    @Test
    fun `an ad break starting at the tail is left out without renumbering`() {
        val scan = AdFilter.filter(playlist(10, "L1", "L2", "L3", "|A1", "A2"), remove = true, now = now)
        assertTrue(scan.isAdBreak)
        assertTrue(scan.removed)
        assertEquals(listOf("L1", "L2", "L3"), uris(scan.playlist))
        assertEquals(10, mediaSeq(scan.playlist))
        assertEquals("MIDROLL", scan.rollType)
        assertEquals(Instant.parse("2026-11-23T10:00:10Z"), scan.adBreakEndsAt)
        assertFalse(scan.playlist.contains("PREFETCH"))
    }

    @Test
    fun `an ad break ending at the head is dropped and the sequence moves on`() {
        val scan = AdFilter.filter(playlist(20, "A3", "A4", "|L5", "L6"), remove = true, now = now)
        assertEquals(listOf("L5", "L6"), uris(scan.playlist))
        assertEquals(22, mediaSeq(scan.playlist)) // L5 keeps its number 22
        assertTrue(scan.playlist.contains("#EXT-X-DISCONTINUITY\n"))
    }

    @Test
    fun `dropped discontinuities move the discontinuity sequence on`() {
        val scan = AdFilter.filter(playlist(30, "L1", "|A1", "A2", "|L2"), remove = true, now = now)
        assertEquals(listOf("L2"), uris(scan.playlist))
        assertEquals(33, mediaSeq(scan.playlist))
        assertTrue(scan.playlist.contains("#EXT-X-DISCONTINUITY-SEQUENCE:1\n"))
    }

    @Test
    fun `a playlist of only ads becomes empty but keeps counting`() {
        val scan = AdFilter.filter(playlist(40, "A1", "A2", "A3"), remove = true, now = now)
        assertEquals(emptyList<String>(), uris(scan.playlist))
        assertEquals(40, mediaSeq(scan.playlist))
        assertEquals(0, scan.liveSegments)
    }

    @Test
    fun `ads are only detected, not removed, in support mode`() {
        val p = playlist(10, "L1", "|A1", "A2")
        val scan = AdFilter.filter(p, remove = false, now = now)
        assertSame(p, scan.playlist)
        assertEquals(2, scan.adSegments)
        assertFalse(scan.removed)
    }

    @Test
    fun `ads found only through the date range are caught`() {
        val scan = AdFilter.filter(playlist(5, "L1", "L2", "|a1", "a2"), remove = true, now = now)
        assertEquals(2, scan.adSegments)
        assertEquals(listOf("L1", "L2"), uris(scan.playlist))
    }

    @Test
    fun `an ad break in the middle drops everything up to its end`() {
        val scan = AdFilter.filter(playlist(50, "L1", "|A1", "|L2", "L3"), remove = true, now = now)
        assertEquals(listOf("L2", "L3"), uris(scan.playlist))
        assertEquals(52, mediaSeq(scan.playlist))
    }

    @Test
    fun `ad slots are filled from the backup stream in place`() {
        val p = playlist(60, "L1", "L2", "|A1", "A2", "|L3")
        val backup = mapOf(
            Instant.parse("2026-11-23T10:00:04Z") to app.ultraviolet.twitch.playback.Replacement("https://backup/B1.ts", 2.0),
            Instant.parse("2026-11-23T10:00:06Z") to app.ultraviolet.twitch.playback.Replacement("https://backup/B2.ts", 2.0),
        )
        val scan = AdFilter.filter(p, remove = true, now = now, replace = { t -> backup[t] })
        assertEquals(2, scan.replaced)
        assertTrue(scan.fullyReplaced)
        assertEquals(60, mediaSeq(scan.playlist)) // nothing cut: every segment keeps its number
        val lines = scan.playlist.lines()
        assertTrue(lines.contains("https://backup/B1.ts") && lines.contains("https://backup/B2.ts"))
        assertFalse(scan.playlist.contains("Amazon"))
        assertEquals(listOf("L1", "L2", "L3"), uris(scan.playlist))
        // Twitch's discontinuity markers around the break stay where they were.
        assertEquals(2, lines.count { it == "#EXT-X-DISCONTINUITY" })
    }

    @Test
    fun `ad slots without a backup segment yet are cut as before`() {
        val p = playlist(70, "L1", "|A1", "A2", "A3")
        val backup = mapOf(Instant.parse("2026-11-23T10:00:02Z") to app.ultraviolet.twitch.playback.Replacement("https://backup/B1.ts", 2.0))
        val scan = AdFilter.filter(p, remove = true, now = now, replace = { t -> backup[t] })
        assertEquals(1, scan.replaced)
        assertFalse(scan.fullyReplaced)
        assertEquals(70, mediaSeq(scan.playlist))
        assertTrue(scan.playlist.contains("https://backup/B1.ts"))
        assertFalse(scan.playlist.contains("A2.ts") || scan.playlist.contains("A3.ts"))
    }

    @Test
    fun `live segments of a playlist`() {
        val segs = AdFilter.liveSegments(playlist(0, "L1", "|A1", "|L2"))
        assertEquals(listOf("https://cdn.example/L1.ts", "https://cdn.example/L2.ts"), segs.map { it.uri })
        assertEquals(Instant.parse("2026-11-23T10:00:04Z"), segs[1].programDateTime)
        assertEquals(2.0, segs[0].durationSeconds, 0.001)
    }

    @Test
    fun `slots already cut from the head are not handed out again`() {
        val p = playlist(80, "|A1", "A2", "|L1")
        val first = AdFilter.filter(p, remove = true, now = now)
        assertEquals(82L, first.mediaSequence)
        // A backup for A1/A2 shows up afterwards: the player was told 80-81 are gone, so they stay gone.
        val later = AdFilter.filter(p, remove = true, now = now, replace = { app.ultraviolet.twitch.playback.Replacement("https://backup/B.ts", 2.0) }, minMediaSequence = first.mediaSequence)
        assertEquals(82, mediaSeq(later.playlist))
        assertEquals(listOf("L1"), uris(later.playlist))
        assertFalse(later.playlist.contains("backup"))
    }

    @Test
    fun `reports ad segment urls, the roll type and an early stitched signal`() {
        val scan = AdFilter.filter(playlist(10, "L1", "|A1", "A2"), remove = true, now = now)
        assertEquals(listOf("https://cdn.example/A1.ts", "https://cdn.example/A2.ts"), scan.adSegmentUris)
        assertTrue(scan.adSignalled && scan.adsHaveTimes)
        // A DATERANGE announcing stitched ads before any ad segment is in the playlist:
        val early = playlist(10, "L1", "L2", adRange = false).replace(
            "#EXT-X-TWITCH-ELAPSED-SECS:100.0\n",
            "#EXT-X-TWITCH-ELAPSED-SECS:100.0\n#EXT-X-DATERANGE:ID=\"stitched-ad-9\",CLASS=\"twitch-stitched-ad\",START-DATE=\"2026-11-23T10:01:00Z\",X-TV-TWITCH-AD-ROLL-TYPE=\"PREROLL\"\n",
        )
        val e = AdFilter.filter(early, remove = true, now = now)
        assertFalse(e.isAdBreak)
        assertTrue(e.adSignalled)
        assertEquals("PREROLL", e.rollType)
    }

    @Test
    fun `unfilled slots only at the tail mean the backup is just behind, not misaligned`() {
        val p = playlist(90, "L1", "|A1", "A2", "A3")
        val backup = mapOf(
            Instant.parse("2026-11-23T10:00:02Z") to app.ultraviolet.twitch.playback.Replacement("https://backup/B1.ts", 2.0),
            Instant.parse("2026-11-23T10:00:04Z") to app.ultraviolet.twitch.playback.Replacement("https://backup/B2.ts", 2.0),
        )
        val scan = AdFilter.filter(p, remove = true, now = now, replace = { t -> backup[t] })
        assertEquals(2, scan.replaced)
        assertTrue(scan.unfilledOnlyAtTail)
        assertEquals(listOf(Instant.parse("2026-11-23T10:00:06Z")), scan.unfilledAdTimes)
        // A hole before a filled slot is a real gap.
        val holes = AdFilter.filter(p, remove = true, now = now, replace = { t -> backup[t]?.takeIf { t.epochSecond % 4 == 0L } })
        assertFalse(holes.unfilledOnlyAtTail)
    }

    @Test
    fun `prefetch lines come back once the playlist ends in live segments again`() {
        val scan = AdFilter.filter(playlist(20, "A3", "A4", "|L5", "L6"), remove = true, now = now)
        assertTrue(scan.playlist.contains("#EXT-X-TWITCH-PREFETCH:https://cdn.example/next.ts"))
    }

    @Test
    fun `ad segments without their own time get one counted on from the last`() {
        val lines = playlist(0, "L1", "|A1", "A2", adRange = false).lines()
        // Take the times off the ad segments (the PROGRAM-DATE-TIME line right before an ad's EXTINF).
        val p = lines.filterIndexed { i, line ->
            !(line.startsWith("#EXT-X-PROGRAM-DATE-TIME") && lines.getOrNull(i + 1)?.contains("Amazon") == true)
        }.joinToString("\n")
        assertEquals(1, p.lines().count { it.startsWith("#EXT-X-PROGRAM-DATE-TIME") })
        val backup = app.ultraviolet.twitch.playback.Replacement("https://backup/B.ts", 2.0)
        val times = mutableListOf<Instant>()
        val scan = AdFilter.filter(p, remove = true, now = now, replace = { t -> times += t; backup })
        assertTrue(scan.adsHaveTimes)
        assertEquals(listOf(Instant.parse("2026-11-23T10:00:02Z"), Instant.parse("2026-11-23T10:00:04Z")), times)
        assertEquals(2, scan.replaced)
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
        val out = app.ultraviolet.twitch.playback.LowLatencyPlaylist.addPrefetchSegments(after)
        assertTrue(out.contains("#EXTINF:2.000,live\nhttps://cdn.example/next.ts"))
        val during = playlist(0, "L1", "L2", "|A1")
        assertSame(during, app.ultraviolet.twitch.playback.LowLatencyPlaylist.addPrefetchSegments(during))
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

    private fun uris(text: String) = text.lines().filter { it.startsWith("https://cdn.example/") }.map { it.substringAfterLast('/').removeSuffix(".ts") }

    @Test
    fun `an empty title among live ones is an ad, as in vaft`() {
        val scan = AdFilter.filter(playlist(listOf("live", "live", "", "")), remove = true, now = base)
        assertEquals(2, scan.adSegments)
        assertEquals(listOf("s0", "s1"), uris(scan.playlist))
        assertEquals(listOf("s0", "s1"), AdFilter.liveSegments(playlist(listOf("live", "live", ""))).map { it.uri.substringAfterLast('/').removeSuffix(".ts") })
    }

    @Test
    fun `a playlist without any titles is not cut`() {
        val p = playlist(listOf("", "", ""))
        val scan = AdFilter.filter(p, remove = true, now = base)
        assertEquals(0, scan.adSegments)
        assertSame(p, scan.playlist)
        assertEquals(3, AdFilter.liveSegments(p).size)
    }

    @Test
    fun `an ad date range without an end announces the break but marks no live segment`() {
        val open = "#EXT-X-DATERANGE:ID=\"stitched-ad-7\",CLASS=\"twitch-stitched-ad\",START-DATE=\"${base.plusSeconds(2)}\"," +
            "X-TV-TWITCH-AD-ROLL-TYPE=\"MIDROLL\""
        val scan = AdFilter.filter(playlist(listOf("live", "live", "live", "live"), open), remove = true, now = base)
        assertEquals(0, scan.adSegments)
        assertEquals(4, scan.liveSegments)
        assertTrue(scan.adSignalled)
        assertEquals("MIDROLL", scan.rollType)
        // The titles still decide: ads in it are cut.
        val withAds = AdFilter.filter(playlist(listOf("live", "Amazon|1", "Amazon|2"), open), remove = true, now = base)
        assertEquals(listOf("s0"), uris(withAds.playlist))
        // And low latency stays careful while it's there.
        assertTrue(AdFilter.adUpcomingOrOngoing(playlist(listOf("live", "live"), open)))
    }

    @Test
    fun `an ad date range with an END-DATE covers up to it`() {
        val range = "#EXT-X-DATERANGE:ID=\"stitched-ad-8\",CLASS=\"twitch-stitched-ad\",START-DATE=\"${base.plusSeconds(2)}\"," +
            "END-DATE=\"${base.plusSeconds(6)}\""
        val scan = AdFilter.filter(playlist(listOf("live", "live", "live", "live"), range), remove = true, now = base)
        assertEquals(2, scan.adSegments)
        assertEquals(base.plusSeconds(6), scan.adBreakEndsAt)
    }
}
