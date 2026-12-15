package app.ultraviolet.playback

import org.junit.Assert.assertEquals
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

class EarMixTest {
    private fun stereo(vararg samples: Int): ByteBuffer {
        val b = ByteBuffer.allocate(samples.size * 2).order(ByteOrder.nativeOrder())
        samples.forEach { b.putShort(it.toShort()) }
        return b.flip() as ByteBuffer
    }

    private fun ByteBuffer.samples() = (position() until limit() step 2).map { getShort(it).toInt() }

    @Test fun `both ears leave the sound as it is`() {
        val b = stereo(100, -200, 300, 400)
        EarMix.apply(b, Ear.Both)
        assertEquals(listOf(100, -200, 300, 400), b.samples())
    }

    @Test fun `left ear gets both channels mixed, right is silent`() {
        val b = stereo(100, 300, -1000, 0)
        EarMix.apply(b, Ear.Left)
        assertEquals(listOf(200, 0, -500, 0), b.samples())
    }

    @Test fun `right ear gets both channels mixed, left is silent`() {
        val b = stereo(100, 300, Short.MAX_VALUE.toInt(), Short.MAX_VALUE.toInt())
        EarMix.apply(b, Ear.Right)
        assertEquals(listOf(0, 200, 0, Short.MAX_VALUE.toInt()), b.samples()) // no overflow at full scale
    }

    @Test fun `only the frames from the position on are changed`() {
        val b = stereo(10, 10, 100, 300)
        b.position(4)
        EarMix.apply(b, Ear.Left)
        b.position(0)
        assertEquals(listOf(10, 10, 200, 0), b.samples())
    }
}
