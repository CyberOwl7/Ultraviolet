package app.ultraviolet.playback

import java.nio.ByteBuffer
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max

/**
 * Makes 16-bit interleaved PCM louder than it came ([StreamLevel.boost]) without clipping: the whole signal gets the
 * gain, and where that would go over full scale (an alert or a scream in a quiet stream) the gain gives way for the
 * moment instead of the waveform being cut flat. The channels share one gain, so the stereo picture stays put.
 * Stateful: one per audio sink, fed buffers in order on the audio thread.
 */
class BoostLimiter(sampleRate: Int, private val channels: Int) {
    private val attack = coefficient(ATTACK_MS, sampleRate)
    private val release = coefficient(RELEASE_MS, sampleRate)
    private val ramp = coefficient(RAMP_MS, sampleRate)

    private var envelope = 0f
    private var gain = 1f

    /** No boost, and none fading out: the sound may pass untouched. */
    val idle: Boolean get() = gain == 1f

    /** After a seek or a flush, the loudness measured before says nothing about what comes. The boost stays. */
    fun reset() {
        envelope = 0f
    }

    /** Rewrites the frames of [buffer] between its position and limit, in place, gliding to [wanted] (1: as it came). */
    fun process(buffer: ByteBuffer, wanted: Float) {
        if (idle && wanted <= 1f) return
        val bytesPerFrame = 2 * channels
        var at = buffer.position()
        val end = buffer.limit()
        while (at + bytesPerFrame <= end) {
            gain += ramp * (wanted - gain)
            if (abs(wanted - gain) < SNAP) gain = wanted
            var peak = 0
            for (ch in 0 until channels) peak = max(peak, abs(buffer.getShort(at + 2 * ch).toInt()))
            val x = peak / FULL_SCALE
            envelope += (if (x > envelope) attack else release) * (x - envelope)
            // Never under 1: sound that was this loud already stays as it came.
            val g = if (envelope * gain > NightCompressor.KNEE) (NightCompressor.KNEE / envelope).coerceIn(1f, max(1f, gain)) else gain
            if (g != 1f) {
                for (ch in 0 until channels) {
                    val i = at + 2 * ch
                    // What slips past before the gain comes down is rounded off.
                    val y = NightCompressor.softClip(buffer.getShort(i) / FULL_SCALE * g)
                    buffer.putShort(i, (y * FULL_SCALE).toInt().coerceIn(-32768, 32767).toShort())
                }
            }
            at += bytesPerFrame
        }
    }

    private fun coefficient(ms: Float, sampleRate: Int): Float = 1f - exp(-1f / (ms * sampleRate / 1000f))

    private companion object {
        const val ATTACK_MS = 1f
        const val RELEASE_MS = 250f
        const val RAMP_MS = 30f
        const val SNAP = 0.002f
        const val FULL_SCALE = 32768f
    }
}
