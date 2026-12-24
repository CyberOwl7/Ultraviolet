package app.ultraviolet.twitch

import app.ultraviolet.twitch.playback.MutedPart
import app.ultraviolet.twitch.playback.MutedSound
import app.ultraviolet.twitch.playback.SoundSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MutedSoundTest {
    private val video = "https://d2nvs31859zcd8.cloudfront.net/ab12_streamer_316_1766"
    private fun part(number: Int, quality: String = "720p60") = MutedPart(video, quality, number.toString(), "ts")

    @Test fun `muted parts are known by their file's name`() {
        assertEquals(part(270), MutedPart.of("$video/720p60/270-muted.ts"))
        assertEquals(part(270, "chunked"), MutedPart.of("$video/chunked/270-unmuted.ts"))
        assertEquals("mp4", MutedPart.of("$video/audio_only/7-muted.mp4")?.extension)
        assertNull(MutedPart.of("$video/720p60/270.ts"))
        assertNull(MutedPart.of("$video/720p60/index-muted-X1Y2.m3u8"))
        assertNull(MutedPart.of("$video/720p60/init-0.mp4"))
    }

    @Test fun `where a part's sound may be`() {
        val part = MutedPart.of("$video/720p60/270-unmuted.mp4?t=1")!!
        assertEquals("$video/720p60/270-muted.mp4?t=1", part.silent)
        assertEquals("$video/720p60/270.mp4?t=1", part.url(SoundSource(null, "", SoundSource.Asked.Website)))
        assertEquals("$video/audio_only/270-unmuted.mp4?t=1", part.url(SoundSource("audio_only", "-unmuted", SoundSource.Asked.App)))
    }

    @Test fun `when the muted parts of a video are on`() {
        val playlist = """
            #EXTM3U
            #EXT-X-TARGETDURATION:10
            #EXTINF:10.000,
            0.ts
            #EXTINF:10.000,
            1-muted.ts
            #EXTINF:9.500,
            2-unmuted.ts
            #EXTINF:10.000,
            3.ts
            #EXT-X-ENDLIST
        """.trimIndent()
        assertEquals(
            listOf(10_000L..19_999L to part(1), 20_000L..29_499L to part(2)),
            MutedPart.listed(playlist, "$video/720p60/index-muted-X1Y2.m3u8"),
        )
        assertEquals(emptyList<Any>(), MutedPart.listed(playlist.replace("muted.", "."), "$video/720p60/index-dvr.m3u8"))
    }

    @Test fun `the quality that plays is asked first, and isn't asked for its own sound`() {
        val sources = MutedSound().sources(part(271), large = true)
        assertEquals(listOf(null, null, null, null), sources.take(4).map { it.quality })
        assertFalse(sources.any { it.quality == "720p60" })
        assertTrue(sources.any { it.quality == "1080p60" })
    }

    @Test fun `no large files over mobile data, or when they take too long`() {
        val known = MutedSound()
        assertFalse(known.sources(part(271), large = false).any { it.large })
        assertTrue(known.sources(part(271), large = true).any { it.large })
        known.tooSlow(part(271))
        assertFalse(known.sources(part(272), large = true).any { it.large })
    }

    @Test fun `what is gone isn't asked for again`() {
        val known = MutedSound()
        val first = known.sources(part(271), large = false).first()
        known.gone(part(271), first)
        assertFalse(first in known.sources(part(271), large = false))
        assertEquals("another part may have it", first, known.sources(part(272), large = false).first())
    }

    @Test fun `what a video never had is only asked for now and then`() {
        val known = MutedSound()
        for (n in 271..274) for (source in known.sources(part(n), large = true)) known.gone(part(n), source)
        assertEquals(emptyList<Any>(), known.sources(part(275), large = true))
        assertEquals("a try every ten parts", 4, known.sources(part(280), large = true).count { it.quality == null })
        val other = part(275).copy(video = "$video-2")
        assertTrue(known.sources(other, large = true).isNotEmpty())
    }

    @Test fun `what worked before in a video goes on being asked for`() {
        val known = MutedSound()
        val spare = SoundSource.ALL.single { it.quality == null && it.suffix == "-unmuted" }
        known.sources(part(270), large = false)
        known.plays(part(270), spare)
        for (n in 271..276) for (source in known.sources(part(n), large = false)) known.gone(part(n), source)
        assertEquals(listOf(spare), known.sources(part(277), large = false))
    }

    @Test fun `the rest of a part comes from the file it began with`() {
        val known = MutedSound()
        val (_, second) = known.sources(part(271), large = false)
        assertTrue("nothing known", known.sources(part(271), large = false, resumed = true).size > 1)
        known.plays(part(271), second)
        assertEquals(listOf(second), known.sources(part(271), large = false, resumed = true))
        known.plays(part(271), null)
        assertEquals("silence goes on", emptyList<Any>(), known.sources(part(271), large = false, resumed = true))
        assertTrue("from the start again", known.sources(part(271), large = false).size > 1)
    }

    @Test fun `which parts play in silence`() {
        val known = MutedSound()
        val source = known.sources(part(271), large = false).first()
        assertFalse(known.isSilent(part(271)))
        known.plays(part(271), null)
        assertTrue(known.isSilent(part(271)))
        assertFalse(known.isSilent(part(272)))
        known.plays(part(271), source)
        assertFalse("found later", known.isSilent(part(271)))
    }
}
