package app.ultraviolet.playback

import android.content.Context
import android.os.SystemClock
import androidx.media3.common.C
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.ForwardingAudioSink
import app.ultraviolet.debug.DebugLog
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.min

/**
 * Keeps the sound on the picture's clock across splices (ad slots filled from a backup copy, Twitch's own ad
 * pods, a stream that dropped and came back).
 *
 * Media3's DefaultAudioSink plays decoded audio back to back and only re-aligns it to its timestamps when they are
 * more than 200 ms off. Smaller jumps, which every splice of two encodings causes (the next segment starts a bit
 * before or after where the last one's sound ended), are played as they come: the sound then runs up to 200 ms
 * ahead of or behind the picture until the next big jump, and the waveform breaks at the splice (a pop).
 *
 * This sink in front of it compares each buffer's timestamp with where the sound so far ends:
 * - overlap (the new sound starts before that): the overlapping part is dropped;
 * - gap (it starts later): silence fills it;
 * either way, and after a seek or a jump DefaultAudioSink re-aligns itself, the next few milliseconds fade in so
 * the break in the waveform doesn't click. Differences under [TOLERANCE_US] (rounding, AAC frame jitter) and over
 * [RESYNC_US] (left to DefaultAudioSink) are passed through. 16-bit PCM only (what the decoders give by default);
 * anything else goes straight through.
 *
 * Night mode ([NightMode]) compresses the sound here too ([NightCompressor]), before [routing] (the multi-view's
 * tiles) sends stereo sound to one ear only ([EarMix]): each tile is compressed on its own sound, then placed. Between
 * the two comes the boost for quiet streams ([StreamLevel], [BoostLimiter]).
 */
@UnstableApi
class SyncedAudioSink(
    sink: AudioSink,
    private val routing: EarRouting? = null,
    private val level: StreamLevel? = null,
    /** Whether [NightMode] applies to this player. */
    private val nightMode: Boolean = true,
) : ForwardingAudioSink(sink) {
    private var bytesPerFrame = 0 // 0: not 16-bit PCM, pass everything through
    private var channels = 0
    private var sampleRate = 0

    private var anchorUs = C.TIME_UNSET // timestamp of the first frame since the last re-alignment
    private var framesSinceAnchor = 0L
    private var fadeNext = true

    /** The renderer's buffer being written (it calls again with the same one until it's all taken). */
    private var current: ByteBuffer? = null
    /** What is actually handed on for [current]: itself, or a faded / trimmed copy. */
    private var outgoing: ByteBuffer? = null
    private var outgoingPtsUs = 0L
    private var silence: ByteBuffer? = null
    private var silencePtsUs = 0L
    /** Reused for the night mode and one-ear copies of the decoder's (read-only) buffers: one is out at a time. */
    private var earScratch: ByteBuffer? = null
    /** Night mode's state for this player's sound (null: not 16-bit PCM). */
    private var night: NightCompressor? = null
    private var limiter: BoostLimiter? = null

    private var lastLogMs = 0L
    private var corrections = 0

    override fun configure(config: AudioSink.AudioSinkConfig) {
        val f = config.format
        val pcm16 = f.sampleMimeType == MimeTypes.AUDIO_RAW && f.pcmEncoding == C.ENCODING_PCM_16BIT
        channels = f.channelCount
        sampleRate = f.sampleRate
        bytesPerFrame = if (pcm16 && channels > 0 && sampleRate > 0) 2 * channels else 0
        night = if (bytesPerFrame > 0 && nightMode) NightCompressor(sampleRate, channels, NightMode.enabled) else null
        limiter = if (bytesPerFrame > 0 && level != null) BoostLimiter(sampleRate, channels) else null
        clear()
        super.configure(config)
    }

    override fun handleBuffer(buffer: ByteBuffer, presentationTimeUs: Long, encodedAccessUnitCount: Int): Boolean {
        if (bytesPerFrame == 0) return super.handleBuffer(buffer, presentationTimeUs, encodedAccessUnitCount)
        if (buffer !== current) start(buffer, presentationTimeUs)
        silence?.let { s ->
            if (!super.handleBuffer(s, silencePtsUs, 1)) return false
            silence = null
        }
        val out = outgoing ?: buffer
        if (out.hasRemaining() && !super.handleBuffer(out, outgoingPtsUs, encodedAccessUnitCount)) return false
        buffer.position(buffer.limit())
        current = null
        outgoing = null
        return true
    }

    override fun handleDiscontinuity() {
        // A seek or a new period: DefaultAudioSink re-aligns on the next buffer; so does this.
        anchorUs = C.TIME_UNSET
        fadeNext = true
        super.handleDiscontinuity()
    }

    override fun flush() {
        clear()
        super.flush()
    }

    override fun reset() {
        clear()
        super.reset()
    }

    private fun clear() {
        anchorUs = C.TIME_UNSET
        framesSinceAnchor = 0
        fadeNext = true
        current = null
        outgoing = null
        silence = null
        night?.reset()
        limiter?.reset()
    }

    /** A new buffer from the decoder: decides what goes out for it (see the class comment). */
    private fun start(buffer: ByteBuffer, ptsUs: Long) {
        current = buffer
        outgoing = null
        outgoingPtsUs = ptsUs
        val frames = (buffer.remaining() / bytesPerFrame).toLong()
        val plan = if (anchorUs == C.TIME_UNSET) null else AudioSplice.plan(ptsUs, anchorUs + framesToUs(framesSinceAnchor), frames, sampleRate)
        when {
            plan == null || plan.resync -> {
                anchorUs = ptsUs
                framesSinceAnchor = frames
                if (plan?.resync == true) fadeNext = true
            }
            plan.silenceFrames > 0 -> {
                val bytes = (plan.silenceFrames * bytesPerFrame).toInt()
                silence = ByteBuffer.allocateDirect(bytes).order(ByteOrder.nativeOrder()) // zeros
                silencePtsUs = ptsUs - framesToUs(plan.silenceFrames)
                framesSinceAnchor += plan.silenceFrames + frames
                fadeNext = true
                noteCorrection(plan.driftUs)
            }
            plan.dropFrames > 0 -> {
                val drop = min(plan.dropFrames, frames)
                buffer.position(buffer.position() + (drop * bytesPerFrame).toInt())
                outgoingPtsUs = ptsUs + framesToUs(drop)
                framesSinceAnchor += frames - drop
                fadeNext = true
                noteCorrection(plan.driftUs)
            }
            else -> framesSinceAnchor += frames
        }
        if (fadeNext && buffer.hasRemaining()) {
            outgoing = fadedCopy(buffer)
            fadeNext = false
        }
        val nightOn = NightMode.enabled
        night?.let { n ->
            if ((nightOn || !n.idle) && buffer.hasRemaining()) {
                val out = outgoing ?: scratchCopy(buffer)
                n.process(out, nightOn)
                outgoing = out
            }
        }
        val boost = level?.boost ?: 1f
        limiter?.let { l ->
            if ((boost > 1f || !l.idle) && buffer.hasRemaining()) {
                val out = outgoing ?: scratchCopy(buffer)
                l.process(out, boost)
                outgoing = out
            }
        }
        val ear = routing?.ear ?: Ear.Both
        if (ear != Ear.Both && channels == 2 && buffer.hasRemaining()) {
            val out = outgoing ?: scratchCopy(buffer)
            EarMix.apply(out, ear)
            outgoing = out
        }
    }

    private fun scratchCopy(buffer: ByteBuffer): ByteBuffer {
        val size = buffer.remaining()
        val scratch = earScratch?.takeIf { it.capacity() >= size }
            ?: ByteBuffer.allocateDirect(size).order(ByteOrder.nativeOrder()).also { earScratch = it }
        scratch.clear()
        scratch.put(buffer.duplicate()).flip()
        return scratch
    }

    /** A copy of [buffer] whose first [FADE_US] rise from silence (decoder buffers are read-only). */
    private fun fadedCopy(buffer: ByteBuffer): ByteBuffer {
        val src = buffer.duplicate().order(ByteOrder.nativeOrder())
        val copy = ByteBuffer.allocateDirect(src.remaining()).order(ByteOrder.nativeOrder())
        copy.put(src).flip()
        val fadeFrames = min((FADE_US * sampleRate / 1_000_000).toInt(), copy.remaining() / bytesPerFrame)
        for (frame in 0 until fadeFrames) {
            val gain = (frame + 1).toFloat() / (fadeFrames + 1)
            for (ch in 0 until channels) {
                val at = frame * bytesPerFrame + ch * 2
                copy.putShort(at, (copy.getShort(at) * gain).toInt().toShort())
            }
        }
        return copy
    }

    private fun framesToUs(frames: Long): Long = frames * 1_000_000L / sampleRate

    private fun noteCorrection(driftUs: Long) {
        corrections++
        val now = SystemClock.elapsedRealtime()
        if (now - lastLogMs < LOG_EVERY_MS) return
        lastLogMs = now
        val what = if (driftUs > 0) "gap filled" else "overlap dropped"
        DebugLog.log("playback", "Audio kept on the picture's clock: $what (${abs(driftUs) / 1000} ms; $corrections so far)")
    }

    private companion object {
        const val FADE_US = 6_000L
        const val LOG_EVERY_MS = 10_000L
    }
}

/** The decision of [SyncedAudioSink] for one buffer (pure, for tests). */
object AudioSplice {
    /** Under this, timestamps and sound are taken to agree. */
    const val TOLERANCE_US = 15_000L
    /** Over this DefaultAudioSink re-aligns by itself. */
    const val RESYNC_US = 200_000L

    data class Plan(val driftUs: Long, val silenceFrames: Long = 0, val dropFrames: Long = 0, val resync: Boolean = false)

    /** A buffer of [frames] stamped [ptsUs], where the sound so far ends at [expectedUs]. */
    fun plan(ptsUs: Long, expectedUs: Long, frames: Long, sampleRate: Int): Plan {
        val drift = ptsUs - expectedUs
        return when {
            abs(drift) > RESYNC_US -> Plan(drift, resync = true)
            drift > TOLERANCE_US -> Plan(drift, silenceFrames = drift * sampleRate / 1_000_000L)
            drift < -TOLERANCE_US -> Plan(drift, dropFrames = min(frames, -drift * sampleRate / 1_000_000L))
            else -> Plan(drift)
        }
    }
}

/**
 * ExoPlayer's renderers, with the audio going through [SyncedAudioSink].
 *
 * The catch-up speed goes to the AudioTrack (AudioTrack.setPlaybackParams, API 23+, always here) instead of Media3's
 * Sonic processor. With Sonic, every speed change (CatchUp changes it up to every 500 ms) makes DefaultAudioSink
 * drain the processors to end of stream and flush them: Sonic pads its tail and loses its overlap state, the
 * waveform breaks, and each change pops. The AudioTrack changes the speed inside the output stream, nothing dropped.
 */
@UnstableApi
class SyncedRenderersFactory(
    context: Context,
    private val routing: EarRouting? = null,
    /** How loud this player is, for the boost over 100%. */
    private val level: StreamLevel? = null,
    /** False for past videos and clips: their speed is the viewer's choice (up to 2x), Night mode is live only. */
    live: Boolean = true,
) : DefaultRenderersFactory(context) {
    private val nightMode = live

    init {
        setEnableAudioTrackPlaybackParams(live)
    }

    override fun buildAudioSink(context: Context, enableFloatOutput: Boolean, enableAudioTrackPlaybackParams: Boolean): AudioSink? =
        super.buildAudioSink(context, enableFloatOutput, enableAudioTrackPlaybackParams)?.let { SyncedAudioSink(it, routing, level, nightMode) }
}
