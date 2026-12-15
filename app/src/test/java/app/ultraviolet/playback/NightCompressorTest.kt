package app.ultraviolet.playback

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.sin

class NightCompressorTest {
    private val rate = 48_000

    @Test fun `the curve lowers loud sound and lifts quiet sound`() {
        val loud = 0f + NightCurve.gainDb(0f)
        val speech = -25f + NightCurve.gainDb(-25f)
        val quiet = -55f + NightCurve.gainDb(-55f)
        assertTrue("loud comes down: $loud", loud < -10f)
        assertTrue("speech about as loud: $speech", abs(speech - -25f) < 6f)
        assertTrue("quiet lifted: $quiet", quiet > -45f)
        // From 55 dB between loud and quiet to under 30.
        assertTrue(loud - quiet < 30f)
    }

    @Test fun `silence and hiss are not lifted`() {
        assertEquals(NightCurve.MAKEUP_DB, NightCurve.gainDb(-90f), 0.01f)
        assertTrue(NightCurve.gainDb(-70f) < NightCurve.gainDb(-60f))
    }

    @Test fun `a loud sine comes down and a quiet one comes up`() {
        val loudIn = -1f
        val quietIn = -55f
        assertTrue(levelOut(loudIn) < -9f)
        assertTrue(levelOut(quietIn) > -45f)
    }

    @Test fun `nothing clips`() {
        val c = NightCompressor(rate, 2, on = true)
        val buf = sine(-0.1f, 48_000)
        c.process(buf, on = true)
        var peak = 0
        var at = 0
        while (at < buf.limit()) { peak = max(peak, abs(buf.getShort(at).toInt())); at += 2 }
        assertTrue(peak < 32767)
    }

    @Test fun `off leaves the sound alone, and turning off fades back to it`() {
        val c = NightCompressor(rate, 2, on = false)
        val buf = sine(-20f, 4_800)
        val before = buf.duplicate().order(ByteOrder.nativeOrder())
        c.process(buf, on = false)
        assertEquals(before, buf)
        assertTrue(c.idle)

        val on = NightCompressor(rate, 2, on = true)
        on.process(sine(-20f, 4_800), on = true)
        on.process(sine(-20f, 48_000), on = false) // over the 150 ms fade
        assertTrue(on.idle)
    }

    @Test fun `after a reset a quiet passage isn't held down by the loud one before it`() {
        fun peakOfFirst50ms(c: NightCompressor): Int {
            val buf = sine(-30f, rate / 20)
            c.process(buf, on = true)
            var peak = 0
            var at = 0
            while (at < buf.limit()) { peak = max(peak, abs(buf.getShort(at).toInt())); at += 2 }
            return peak
        }
        val held = NightCompressor(rate, 2, on = true).apply { process(sine(-1f, rate), on = true) }
        val reset = NightCompressor(rate, 2, on = true).apply { process(sine(-1f, rate), on = true); reset() }
        assertTrue(peakOfFirst50ms(reset) > peakOfFirst50ms(held))
    }

    /** dBFS (peak) of the last 100 ms of a two-second stereo sine at [dbIn] after night mode. */
    private fun levelOut(dbIn: Float): Float {
        val c = NightCompressor(rate, 2, on = true)
        val frames = 2 * rate
        val buf = sine(dbIn, frames)
        c.process(buf, on = true)
        var peak = 0
        var at = (frames - rate / 10) * 4
        while (at < buf.limit()) { peak = max(peak, abs(buf.getShort(at).toInt())); at += 2 }
        return 20f * log10(peak / 32768f)
    }

    private fun sine(db: Float, frames: Int): ByteBuffer {
        val amp = 32767 * Math.pow(10.0, db / 20.0)
        val buf = ByteBuffer.allocate(frames * 4).order(ByteOrder.nativeOrder())
        for (i in 0 until frames) {
            val s = (amp * sin(2 * PI * 440 * i / rate)).toInt().toShort()
            buf.putShort(s); buf.putShort(s)
        }
        buf.flip()
        return buf
    }
}
