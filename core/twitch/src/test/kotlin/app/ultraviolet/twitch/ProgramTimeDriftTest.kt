package app.ultraviolet.twitch

import app.ultraviolet.twitch.playback.ProgramTimeDrift
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.Instant

class ProgramTimeDriftTest {
    private val t0 = Instant.parse("2026-11-26T03:00:00Z").toEpochMilli()

    /** Segments [first, first+count) of 2 s; [gapAt]: the first segment after an outage of [gapMs]. */
    private fun playlist(first: Long, count: Int, gapAt: Long? = null, gapMs: Long = 0, discontinuity: Boolean = true) = buildString {
        appendLine("#EXTM3U")
        appendLine("#EXT-X-MEDIA-SEQUENCE:$first")
        for (seq in first until first + count) {
            val shift = if (gapAt != null && seq >= gapAt) gapMs else 0
            if (seq == gapAt && discontinuity) appendLine("#EXT-X-DISCONTINUITY")
            appendLine("#EXT-X-PROGRAM-DATE-TIME:${Instant.ofEpochMilli(t0 + seq * 2000 + shift)}")
            appendLine("#EXTINF:2.000,live")
            appendLine("https://video/$seq.ts")
        }
    }

    @Test
    fun `no gap no drift`() {
        val d = ProgramTimeDrift()
        d.onPlaylist(playlist(0, 5))
        d.onPlaylist(playlist(1, 5))
        assertEquals(0L, d.latestMs)
        assertEquals(0L, d.driftAt(t0 + 9_000))
    }

    @Test
    fun `a reconnect gap stays in Media3's times after the window slides past it`() {
        val d = ProgramTimeDrift()
        d.onPlaylist(playlist(0, 5))
        // 8 s outage before segment 5; then the window moves on until the gap is its first segment.
        for (first in 1L..6L) d.onPlaylist(playlist(first, 5, gapAt = 5, gapMs = 8_000))
        assertEquals(8_000L, d.latestMs)
        // Media3 places segment 6 at t0 + 12 s (durations on from the start); Twitch says t0 + 20 s.
        assertEquals(8_000L, d.driftAt(t0 + 12_500))
        // Media before the gap: no drift.
        assertEquals(0L, d.driftAt(t0 + 3_000))
        assertEquals(t0 + 22_000, d.endOf("https://video/6.ts"))
    }

    @Test
    fun `without a discontinuity Media3 still follows on by duration`() {
        val d = ProgramTimeDrift()
        d.onPlaylist(playlist(0, 5))
        d.onPlaylist(playlist(1, 5, gapAt = 5, gapMs = 3_000, discontinuity = false))
        assertEquals(3_000L, d.latestMs)
    }

    @Test
    fun `reset starts over`() {
        val d = ProgramTimeDrift()
        d.onPlaylist(playlist(0, 5))
        d.onPlaylist(playlist(1, 5, gapAt = 5, gapMs = 3_000))
        d.reset()
        // A new timeline that starts after the gap: Media3's first program time already has it.
        d.onPlaylist(playlist(6, 5, gapAt = 5, gapMs = 3_000))
        assertEquals(0L, d.latestMs)
    }

    @Test
    fun `program times behind real time are measured from the freshest playlist`() {
        val d = ProgramTimeDrift()
        // Segment n ends at t0 + (n + 1) * 2 s by Twitch's stamps; the playlists come 30 s (or more) after that.
        for (first in 0L..3L) d.onPlaylist(playlist(first, 5), nowMs = t0 + (first + 5) * 2_000 + 30_000 + first * 500)
        assertEquals(29_000L, d.behindMs)
        d.reset()
        assertEquals(0L, d.behindMs)
    }

    @Test
    fun `fresh playlists leave program times as they are`() {
        val d = ProgramTimeDrift()
        for (first in 0L..5L) d.onPlaylist(playlist(first, 5), nowMs = t0 + (first + 5) * 2_000 + 1_500)
        assertEquals(0L, d.behindMs)
        // One slow load alone doesn't count.
        d.onPlaylist(playlist(6, 5), nowMs = t0 + 11 * 2_000 + 8_000)
        assertEquals(0L, d.behindMs)
    }
}
