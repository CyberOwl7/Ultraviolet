package app.ultraviolet.twitch.playback

import kotlin.math.abs

/**
 * How long a live stream's chat has to wait so that it doesn't tell what the video hasn't shown yet: how much later
 * than usual the stream plays. "Usual" ([usualMs]) is what people who write in chat see themselves, so a stream that
 * plays as close to live as theirs has its chat right away, as always.
 *
 * Told about the player every second or two ([update]). While the picture stands still on its own (loading, an ad
 * break waited out) the last answer stays for a while: the stream goes on from there, or jumps to live.
 */
class ChatDelay {
    /** One look at the player. */
    data class Look(
        /** Any clock (ms). */
        val now: Long,
        /** Behind the broadcaster by the times of what plays; null: not known. */
        val latencyMs: Long?,
        /** The picture moves. */
        val moving: Boolean,
        /** Paused by hand: played again, it goes on at live. */
        val paused: Boolean = false,
        /** An ad break is filled from the stream's recording. */
        val recording: Boolean = false,
        /** How much older the recording is than its times say ([Splice.recordingBehindMs]); null: not known. */
        val recordingBehindMs: Long? = null,
        /** The channel's low latency is on; null: not known (most have it). */
        val lowLatency: Boolean? = null,
    )

    private var delayMs = 0L
    /** Since when it is late enough to wait for, while chat doesn't wait yet. */
    private var lateSince: Long? = null
    /** When the picture last moved with its latency known. */
    private var knownAt: Long? = null
    /** The recording plays: how much older it is than its times. Kept after the break until the player leaves it. */
    private var recordingMs: Long? = null
    private var recordingUntil: Long? = null

    /** The wait (ms) as of this [look]; 0: none. */
    fun update(look: Look): Long {
        if (look.recording) {
            recordingMs = look.recordingBehindMs ?: RECORDING_MS
            recordingUntil = null
        } else if (recordingMs != null) {
            // The break is over, but what is buffered of the recording still plays, until the player jumps to live.
            val until = recordingUntil ?: (look.now + RECORDING_LEFT_MS).also { recordingUntil = it }
            if (look.now >= until) leftRecording()
        }
        if (look.paused) {
            delayMs = 0
            lateSince = null
            knownAt = null
            return 0
        }
        val shift = recordingMs
        val latency = when {
            !look.moving -> null
            look.latencyMs != null -> look.latencyMs + (shift ?: 0)
            // A stream that started on the recording: nothing in it has a time.
            shift != null -> shift + USUAL_MS
            else -> null
        }
        if (latency == null) {
            if (look.now - (knownAt ?: return 0L) > KEEP_MS) delayMs = 0
            return delayMs
        }
        knownAt = look.now
        val late = (latency - usualMs(look.lowLatency)).coerceIn(0, MAX_MS)
        val wanted = if (late >= (if (delayMs > 0) STOP_MS else START_MS)) late else 0
        if (wanted == 0L || delayMs > 0) lateSince = null
        else if (shift == null) {
            // A stream that just started or stalled usually jumps back to live at once.
            val since = lateSince ?: look.now.also { lateSince = it }
            if (look.now - since < SURE_MS) return 0
            lateSince = null
        }
        if (wanted == 0L || abs(wanted - delayMs) >= STEP_MS) delayMs = wanted
        return delayMs
    }

    /** The player jumped to another moment of the stream. [recording]: still in a break filled from the recording. */
    fun onJump(recording: Boolean) {
        if (!recording) leftRecording()
    }

    /** Another stream, or none. */
    fun reset() {
        delayMs = 0
        lateSince = null
        knownAt = null
        leftRecording()
    }

    private fun leftRecording() {
        recordingMs = null
        recordingUntil = null
    }

    companion object {
        /** Twitch's own player on a channel with low latency, and on one without. */
        const val USUAL_MS = 4_000L
        const val USUAL_NORMAL_MS = 8_000L
        /** Later than usual by this much: chat starts to wait. It stops once it is less than [STOP_MS]. */
        const val START_MS = 3_000L
        const val STOP_MS = 1_500L
        /** It has to be late for this long first. */
        const val SURE_MS = 3_000L
        /** Smaller changes than this aren't worth a new wait. */
        const val STEP_MS = 500L
        const val MAX_MS = 60_000L
        /** The picture stands still (or its latency isn't known) for longer than this: chat goes on without it. */
        const val KEEP_MS = 10_000L
        /** How much older the recording is than its times, where nothing tells. */
        const val RECORDING_MS = 20_000L
        /** What is buffered of the recording has played by then (its segments are 10 s long). */
        const val RECORDING_LEFT_MS = 12_000L

        fun usualMs(lowLatency: Boolean?): Long = if (lowLatency == false) USUAL_NORMAL_MS else USUAL_MS
    }
}
