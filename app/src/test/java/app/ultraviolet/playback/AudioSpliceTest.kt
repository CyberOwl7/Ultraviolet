package app.ultraviolet.playback

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AudioSpliceTest {
    private val rate = 48_000

    @Test fun `small differences pass through`() {
        val p = AudioSplice.plan(ptsUs = 1_010_000, expectedUs = 1_000_000, frames = 1024, sampleRate = rate)
        assertEquals(0L, p.silenceFrames)
        assertEquals(0L, p.dropFrames)
        assertTrue(!p.resync)
    }

    @Test fun `a gap is filled with silence`() {
        val p = AudioSplice.plan(ptsUs = 1_100_000, expectedUs = 1_000_000, frames = 1024, sampleRate = rate)
        assertEquals(4_800L, p.silenceFrames) // 100 ms at 48 kHz
    }

    @Test fun `an overlap is dropped, at most the whole buffer`() {
        assertEquals(2_400L, AudioSplice.plan(950_000, 1_000_000, 4_096, rate).dropFrames) // 50 ms
        assertEquals(1_024L, AudioSplice.plan(850_000, 1_000_000, 1_024, rate).dropFrames)
    }

    @Test fun `big jumps are left to DefaultAudioSink`() {
        assertTrue(AudioSplice.plan(2_000_000, 1_000_000, 1_024, rate).resync)
        assertTrue(AudioSplice.plan(500_000, 1_000_000, 1_024, rate).resync)
    }
}
