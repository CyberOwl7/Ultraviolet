package app.ultraviolet.twitch

import app.ultraviolet.twitch.playback.PlaylistTail
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class PlaylistTailTest {
    private val url = "https://example.test/chunked.m3u8"

    private fun playlist(seq: Long, vararg uris: String) = buildString {
        append("#EXTM3U\n#EXT-X-TARGETDURATION:2\n#EXT-X-MEDIA-SEQUENCE:$seq\n")
        uris.forEach { append("#EXTINF:2.000,live\n").append(it).append('\n') }
    }

    private fun uris(playlist: String) = playlist.lines().filter { it.isNotBlank() && !it.startsWith("#") }

    @Test
    fun `segments handed out before an ad break stay listed after the tail is cut`() {
        val tail = PlaylistTail()
        // Live segments 100-112, then the two prefetch slots (113, 114) the player was handed and loaded.
        tail.hold(url, playlist(100, *Array(13) { "live${100 + it}" }, "pre113", "pre114"))
        // The break starts: Twitch's head moves on, 113 and 114 turn out to be ads and are cut at the tail.
        val out = tail.hold(url, playlist(101, *Array(12) { "live${101 + it}" }))
        // Without them the playlist would end at 112, and Media3 would ask for index 15 of 12 segments.
        assertEquals((101..112).map { "live$it" } + listOf("pre113", "pre114"), uris(out))
        // Next refresh, still in the break: they stay.
        val later = tail.hold(url, playlist(102, *Array(11) { "live${102 + it}" }))
        assertEquals(listOf("pre113", "pre114"), uris(later).takeLast(2))
        assertEquals(13, uris(later).size)
    }

    @Test
    fun `each stretch of early ends is reported once`() {
        val held = mutableListOf<PlaylistTail.Held>()
        val tail = PlaylistTail(onHeld = { held += it })
        tail.hold(url, playlist(100, "a", "b", "c", "d"))
        tail.hold(url, playlist(101, "b"))
        tail.hold(url, playlist(102, "c"))
        assertEquals(listOf(PlaylistTail.Held(url, 102, 103)), held)
        tail.hold(url, playlist(102, "c", "d", "e"))
        tail.hold(url, playlist(103, "d"))
        assertEquals(PlaylistTail.Held(url, 104, 104), held.last())
        assertEquals(2, held.size)
    }

    @Test
    fun `a playlist that reaches as far is left alone`() {
        val tail = PlaylistTail()
        tail.hold(url, playlist(100, "a", "b", "c"))
        val next = playlist(101, "b", "c", "d")
        assertSame(next, tail.hold(url, next))
    }

    @Test
    fun `nothing is put back across a gap or for another playlist`() {
        val tail = PlaylistTail()
        tail.hold(url, playlist(100, "a", "b", "c"))
        val other = playlist(101, "b")
        assertSame(other, tail.hold("https://example.test/other.m3u8", other))
        // The whole window moved past what was handed out.
        val moved = playlist(110, "x", "y")
        assertSame(moved, tail.hold(url, moved))
    }

    @Test
    fun `segments are put back into a playlist with every segment cut`() {
        val tail = PlaylistTail()
        tail.hold(url, playlist(110, "a110", "a111", "a112", "a113", "a114"))
        assertEquals(listOf("a113", "a114"), uris(tail.hold(url, playlist(113))))
    }

    @Test
    fun `a cut longer than six segments is put back whole`() {
        val tail = PlaylistTail()
        tail.hold(url, playlist(100, *Array(15) { "s${100 + it}" }))
        val out = tail.hold(url, playlist(101, *Array(6) { "s${101 + it}" }))
        assertEquals((101..114).map { "s$it" }, uris(out))
    }

    @Test
    fun `segments put back after a backup segment start a discontinuity`() {
        val tail = PlaylistTail()
        tail.hold(url, playlist(100, "m100", "m101", "m102", "m103", "m104"))
        val backup = playlist(101, "m101").trimEnd() + "\n#EXT-X-DISCONTINUITY\n#EXTINF:2.000,live\nb102\n"
        val lines = tail.hold(url, backup).lines()
        assertEquals(listOf("m101", "b102", "m103", "m104"), uris(lines.joinToString("\n")))
        assertEquals("#EXT-X-DISCONTINUITY", lines[lines.indexOf("m103") - 2])
        assertEquals(2, lines.count { it == "#EXT-X-DISCONTINUITY" })
    }
}
