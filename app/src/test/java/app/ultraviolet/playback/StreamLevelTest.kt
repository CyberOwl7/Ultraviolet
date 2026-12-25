package app.ultraviolet.playback

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.sin

class StreamLevelTest {
    private val rate = 48_000

    @Test fun `up to 100 percent is the player's volume, the rest is boost`() {
        val level = StreamLevel(0.4f)
        assertEquals(0.4f, level.playerVolume, 0f)
        assertEquals(1f, level.boost, 0f)
        level.set(2.5f)
        assertEquals(1f, level.playerVolume, 0f)
        assertEquals(2.5f, level.boost, 0f)
        level.set(9f)
        assertEquals(StreamLevel.MAX, level.boost, 0f)
        level.set(Float.NaN)
        assertEquals(1f, level.level.value, 0f)
    }

    @Test fun `the slider goes there and back, and catches at 100 percent`() {
        for (percent in 5..100) assertEquals(percent / 100f, VolumeScale.level(VolumeScale.position(percent / 100f)), if (percent > 95) 0.05f else 0.001f)
        for (step in 24..60) assertEquals(step / 20f, VolumeScale.level(VolumeScale.position(step / 20f)), 0.001f)
        assertEquals(1f, VolumeScale.level(VolumeScale.FULL_AT + 0.02f), 0f)
        assertEquals(0f, VolumeScale.level(0f), 0f)
        assertEquals(StreamLevel.MIN, VolumeScale.level(0.01f), 0f)
        assertEquals(StreamLevel.MAX, VolumeScale.level(1f), 0.001f)
    }

    @Test fun `a quiet stream gets as much louder as asked`() {
        val l = BoostLimiter(rate, 2)
        l.process(sine(0.1f, rate / 2), 3f)
        assertEquals(0.3f, peak(sine(0.1f, rate / 2).also { l.process(it, 3f) }), 0.01f)
    }

    @Test fun `loud moments are held under full scale, not cut flat`() {
        val l = BoostLimiter(rate, 2)
        l.process(sine(0.1f, rate / 2), 3f)
        val loud = sine(0.8f, rate).also { l.process(it, 3f) }
        assertTrue(peak(loud) < 0.985f)
        // Once settled it is still a sine: about as many samples near the top as in one, instead of a flat line there.
        var top = 0
        var n = 0
        for (f in rate / 2 until rate) { n++; if (abs(loud.getShort(f * 4) / 32768f) > 0.88f) top++ }
        assertTrue("$top of $n at the top", top < n / 6)
    }

    @Test fun `sound that is loud already stays as it came`() {
        val l = BoostLimiter(rate, 2)
        l.process(sine(0.5f, rate / 2), 2f)
        assertTrue(peak(sine(0.95f, rate / 2).also { l.process(it, 2f) }) > 0.9f)
    }

    @Test fun `no boost touches nothing, and switching it off glides back`() {
        val l = BoostLimiter(rate, 2)
        val same = sine(0.5f, 4_800)
        l.process(same, 1f)
        assertEquals(sine(0.5f, 4_800), same)
        l.process(sine(0.2f, rate), 3f)
        val end = sine(0.2f, rate).also { l.process(it, 1f) }
        assertTrue(l.idle)
        // No step: neighbours of a 440 Hz sine at three times 0.2 differ by at most 0.035.
        for (f in 1 until rate) assertTrue(abs(end.getShort(f * 4) - end.getShort(f * 4 - 4)) / 32768f < 0.04f)
    }

    private fun sine(amplitude: Float, frames: Int): ByteBuffer {
        val b = ByteBuffer.allocateDirect(frames * 4).order(ByteOrder.nativeOrder())
        for (f in 0 until frames) {
            val s = (amplitude * sin(2 * PI * 440 * f / rate) * 32767).toInt().toShort()
            b.putShort(s).putShort(s)
        }
        b.flip()
        return b
    }

    private fun peak(b: ByteBuffer): Float {
        var p = 0
        for (i in b.limit() / 2 until b.limit() / 2 * 2 step 2) p = max(p, abs(b.getShort(i).toInt()))
        return p / 32768f
    }
}
