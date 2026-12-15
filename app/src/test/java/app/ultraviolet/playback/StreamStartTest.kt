package app.ultraviolet.playback

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class StreamStartTest {
    @After fun forget() = BandwidthMemory.clear()

    @Test fun `a primed playlist is handed out once and only while fresh`() {
        PrimedPlaylists.put("https://u/master.m3u8", "#EXTM3U", now = 1_000)
        assertNull(PrimedPlaylists.take("https://u/other.m3u8", now = 1_000))
        assertEquals("#EXTM3U", PrimedPlaylists.take("https://u/master.m3u8", now = 2_000))
        assertNull(PrimedPlaylists.take("https://u/master.m3u8", now = 2_000)) // used: the next load downloads it
        PrimedPlaylists.put("https://u/old.m3u8", "#EXTM3U", now = 0)
        assertNull(PrimedPlaylists.take("https://u/old.m3u8", now = 61_000))
    }

    @Test fun `newest segment of a media playlist`() {
        val playlist = """
            #EXTM3U
            #EXT-X-TARGETDURATION:2
            #EXTINF:2.000,live
            https://edge/a.ts
            #EXTINF:2.000,live
            b.ts
            #EXT-X-TWITCH-PREFETCH:https://edge/c.ts
        """.trimIndent()
        assertEquals("https://edge/c.ts", StreamPrefetch.newestSegment(playlist))
        assertEquals("b.ts", StreamPrefetch.newestSegment(playlist.substringBefore("#EXT-X-TWITCH-PREFETCH")))
        assertNull(StreamPrefetch.newestSegment("#EXTM3U\n"))
    }

    @Test fun `bandwidth follows the network it was measured on`() {
        val wifi = BandwidthMemory.Known(estimate = 20_000_000, ceiling = 40_000_000)
        // First network the player hears of, nothing known: the initial guess stands.
        assertNull(BandwidthMemory.onSwitch(null, metered = false, current = wifi, guessBps = 10_000_000, nowMs = 0))
        // To mobile data, unknown: no more than the conservative start, room up to the network type's guess.
        assertEquals(
            BandwidthMemory.Known(BandwidthMemory.MOBILE_START_BPS, 6_000_000),
            BandwidthMemory.onSwitch(false, metered = true, current = wifi, guessBps = 6_000_000, nowMs = 0),
        )
        // Back to Wi-Fi, unknown: keeps the (mobile) estimate, may climb to the Wi-Fi guess or what was seen.
        val mobile = BandwidthMemory.Known(3_000_000, 5_000_000)
        assertEquals(BandwidthMemory.Known(3_000_000, 12_000_000), BandwidthMemory.onSwitch(true, metered = false, current = mobile, guessBps = 12_000_000, nowMs = 0))
        // Known: that network's own figures, until they're too old.
        BandwidthMemory.remember(metered = false, known = wifi, nowMs = 0)
        assertEquals(wifi, BandwidthMemory.onSwitch(true, metered = false, current = mobile, guessBps = 1, nowMs = 1_000))
        assertEquals(wifi, BandwidthMemory.onSwitch(null, metered = false, current = mobile, guessBps = 1, nowMs = 1_000))
        assertNull(BandwidthMemory.recall(metered = false, nowMs = BandwidthMemory.MAX_AGE_MS + 1))
    }
}
