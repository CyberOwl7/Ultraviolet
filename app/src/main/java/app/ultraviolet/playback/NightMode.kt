package app.ultraviolet.playback

import android.content.Context
import app.ultraviolet.debug.DebugLog
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.nio.ByteBuffer
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.tanh

/**
 * Night mode (player menu › Night mode, the mini player's moon, a multi-view tile's menu): a compressor on the sound
 * of every player, so speech stays clear at a low volume and loud moments (screams, alerts, music drops) don't blast.
 * One switch for the app, kept across launches; every [SyncedAudioSink] reads it for each buffer, so it is heard
 * within a fraction of a second, fading in and out ([NightCompressor]).
 */
object NightMode {
    private const val FILE = "night_mode"
    private const val KEY = "on"

    private var prefs: android.content.SharedPreferences? = null
    private val _on = MutableStateFlow(false)
    val on: StateFlow<Boolean> = _on.asStateFlow()

    /** Read by the audio thread for every buffer. */
    val enabled: Boolean get() = _on.value

    fun install(context: Context) {
        val p = context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)
        prefs = p
        _on.value = p.getBoolean(KEY, false)
    }

    fun set(on: Boolean) {
        _on.value = on
        prefs?.edit()?.putBoolean(KEY, on)?.apply()
        DebugLog.log("playback", "Night mode ${if (on) "on" else "off"}")
    }

    fun toggle() = set(!enabled)
}

/**
 * The gain night mode gives sound at a level (pure, for tests). Both kinds of compression:
 * - downward: above [DOWN_THRESHOLD_DB], loud sound rises only 1 dB for every [DOWN_RATIO] dB;
 * - upward: below [UP_THRESHOLD_DB], quiet sound (whispers, a far-off mic) is lifted, up to [MAX_BOOST_DB];
 * then [MAKEUP_DB] for everything, so ordinary speech plays about as loud as before. Below [GATE_DB] (room hiss,
 * silence between words) the lift fades out over [GATE_FADE_DB], so pauses don't fill with noise.
 */
object NightCurve {
    const val DOWN_THRESHOLD_DB = -30f
    const val DOWN_RATIO = 4f
    const val UP_THRESHOLD_DB = -42f
    const val UP_RATIO = 2.5f
    const val MAX_BOOST_DB = 15f
    const val GATE_DB = -66f
    const val GATE_FADE_DB = 12f
    const val MAKEUP_DB = 9f

    /** The gain in dB for a level in dBFS. */
    fun gainDb(levelDb: Float): Float {
        val shaped = when {
            levelDb > DOWN_THRESHOLD_DB -> (DOWN_THRESHOLD_DB + (levelDb - DOWN_THRESHOLD_DB) / DOWN_RATIO) - levelDb
            levelDb < UP_THRESHOLD_DB -> {
                val boost = min((UP_THRESHOLD_DB - levelDb) * (1f - 1f / UP_RATIO), MAX_BOOST_DB)
                val gate = if (levelDb >= GATE_DB) 1f else max(0f, 1f - (GATE_DB - levelDb) / GATE_FADE_DB)
                boost * gate
            }
            else -> 0f
        }
        return shaped + MAKEUP_DB
    }
}

/**
 * Night mode's compressor for one player's 16-bit interleaved PCM: the channels share one level (so the stereo
 * picture doesn't wander), a fast attack catches loud moments, a slow release keeps quiet stretches from pumping,
 * and a soft ceiling rounds off whatever slips past before the gain comes down. Switching it on or off fades over
 * [MIX_MS] instead of jumping. Stateful: one per audio sink, fed buffers in order on the audio thread.
 */
class NightCompressor(sampleRate: Int, private val channels: Int, on: Boolean) {
    private val envAttack = coefficient(ENV_ATTACK_MS, sampleRate)
    private val envRelease = coefficient(ENV_RELEASE_MS, sampleRate)
    private val gainDown = coefficient(GAIN_ATTACK_MS, sampleRate)
    private val gainUp = coefficient(GAIN_RELEASE_MS, sampleRate)
    private val mixStep = 1f / max(1f, MIX_MS * sampleRate / 1000f)

    private var envelope = 0f
    private var gain = 1f // rises to the curve's gain from where the sound was, instead of starting loud
    private var target = gain
    private var mix = if (on) 1f else 0f
    private var frame = 0

    /**
     * A seek or a flush: the level measured before it says nothing about the sound after it, so the compressor starts
     * again from unity gain (as when it is switched on), instead of holding a loud passage's low gain into a quiet
     * one. Whether it is on (the fade) stays.
     */
    fun reset() {
        envelope = 0f
        gain = 1f
        target = gain
        frame = 0
    }

    /** Off and fully faded out: nothing left to do. */
    val idle: Boolean get() = mix == 0f

    /** Rewrites the frames of [buffer] between its position and limit, in place; [on] is night mode's switch. */
    fun process(buffer: ByteBuffer, on: Boolean) {
        if (!on && mix == 0f) return
        if (on && mix == 0f) { envelope = 0f; gain = 1f; target = gain }
        val bytesPerFrame = 2 * channels
        var at = buffer.position()
        val end = buffer.limit()
        while (at + bytesPerFrame <= end) {
            var peak = 0
            for (ch in 0 until channels) peak = max(peak, abs(buffer.getShort(at + 2 * ch).toInt()))
            val x = peak / FULL_SCALE
            envelope += (if (x > envelope) envAttack else envRelease) * (x - envelope)
            if (frame and (GAIN_EVERY - 1) == 0) target = dbToGain(NightCurve.gainDb(levelDb(envelope)))
            frame++
            gain += (if (target < gain) gainDown else gainUp) * (target - gain)
            mix = if (on) min(1f, mix + mixStep) else max(0f, mix - mixStep)
            val g = 1f + mix * (gain - 1f)
            for (ch in 0 until channels) {
                val i = at + 2 * ch
                buffer.putShort(i, toPcm(softClip(buffer.getShort(i) / FULL_SCALE * g)))
            }
            at += bytesPerFrame
        }
    }

    companion object {
        const val ENV_ATTACK_MS = 3f
        const val ENV_RELEASE_MS = 150f
        const val GAIN_ATTACK_MS = 8f
        const val GAIN_RELEASE_MS = 350f
        const val MIX_MS = 150f
        /** The gain is worked out again every this many frames (a log and an exp), smoothed in between. */
        private const val GAIN_EVERY = 16
        internal const val FULL_SCALE = 32768f
        /** Over this the soft ceiling bends the waveform toward [CEILING] instead of clipping it. */
        const val KNEE = 0.89f
        const val CEILING = 0.98f

        fun levelDb(linear: Float): Float = if (linear <= 1e-6f) -120f else 20f * log10(linear)

        fun dbToGain(db: Float): Float = 10f.pow(db / 20f)

        fun softClip(x: Float): Float {
            val a = abs(x)
            if (a <= KNEE) return x
            val bent = KNEE + (CEILING - KNEE) * tanh((a - KNEE) / (CEILING - KNEE))
            return if (x < 0) -bent else bent
        }

        internal fun toPcm(x: Float): Short = (x * FULL_SCALE).toInt().coerceIn(-32768, 32767).toShort()

        /** How far a level smoothed over [ms] moves toward the sound's with each frame. */
        internal fun coefficient(ms: Float, sampleRate: Int): Float = 1f - exp(-1f / (ms * sampleRate / 1000f))
    }
}
