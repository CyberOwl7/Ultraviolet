package app.ultraviolet.twitch.playback

import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToLong

/** How to get back to the latency target after playback fell behind (an ad break, a reconnect, a long stall). */
sealed interface RecoveryPlan {
    /** Close enough: the catch-up speed (CatchUp) takes care of it. */
    data object None : RecoveryPlan

    /** Skip [ms] forward inside what is already buffered: instant, nothing is loaded again. */
    data class SkipInBuffer(val ms: Long) : RecoveryPlan

    /** Seek to the live edge: loads the newest segments again, so it costs a short rebuffer. */
    data object JumpToLive : RecoveryPlan
}

/**
 * Decides between catching up by speed and jumping, after something left playback behind its target. Catching up
 * 10 s at 1.15x takes over a minute; a jump costs one short rebuffer. So: small distances are left to the
 * catch-up speed, anything that would take longer than [LatencyMode]'s patience is skipped inside the buffer when
 * that's possible (no rebuffer at all), and jumped otherwise.
 *
 * Pure and clock-free (see CatchUp).
 */
object LiveRecovery {
    /** Never jump for less than this behind the target: the speed handles it in a few seconds. */
    fun minJumpBehindMs(mode: LatencyMode): Long = when (mode) {
        LatencyMode.Low -> 2_000
        LatencyMode.Normal -> 4_000
    }

    /** Longest acceptable catch-up by speed, in seconds of playback, before a jump is the better deal. */
    fun patienceSeconds(mode: LatencyMode): Long = when (mode) {
        LatencyMode.Low -> 15
        LatencyMode.Normal -> 30
    }

    /**
     * How far behind the target playback may be before skipping/jumping: what [maxSpeed] makes up within the
     * mode's patience, at least [minJumpBehindMs]. With catching up off (1x) only the minimum applies.
     */
    fun jumpBehindMs(mode: LatencyMode, maxSpeed: Float): Long {
        val bySpeed = ((maxSpeed - 1f).coerceAtLeast(0f) * patienceSeconds(mode) * 1_000).roundToLong()
        return max(minJumpBehindMs(mode), bySpeed)
    }

    /**
     * [behindTargetMs]: how far playback is behind the current target (LatencyGovernor's; null when unknown);
     * [bufferedMs]: media buffered ahead of the playhead; [keepBufferedMs]: what a skip leaves buffered (CatchUp's
     * ease-stop level, which grows with the target's headroom). A skip never lands closer to live than the target,
     * and a jump goes to the target (PlaybackService seeks to it, not to Media3's default position).
     */
    fun plan(
        mode: LatencyMode,
        behindTargetMs: Long?,
        bufferedMs: Long,
        maxSpeed: Float,
        keepBufferedMs: Long = mode.easeStopBufferMs,
    ): RecoveryPlan {
        val behind = behindTargetMs ?: return RecoveryPlan.None
        if (behind <= jumpBehindMs(mode, maxSpeed)) return RecoveryPlan.None
        // Keep enough buffered after the skip not to stall straight away (as the startup skip does).
        val skippable = bufferedMs - maxOf(keepBufferedMs, mode.easeStopBufferMs)
        // Close enough to the target after the skip that the speed covers the rest.
        if (skippable > 0 && behind - skippable <= mode.startCatchUpMs) return RecoveryPlan.SkipInBuffer(min(behind, skippable))
        return RecoveryPlan.JumpToLive
    }
}

/**
 * Waits between attempts to load the stream again while the network is gone or Twitch doesn't answer:
 * [firstMs], doubling up to [maxMs]. Short enough that playback resumes within a few seconds of the network
 * coming back, long enough not to hammer the radio (and the battery) while it's away.
 */
class RetryBackoff(private val firstMs: Long = 1_000, private val maxMs: Long = 8_000) {
    /** The wait before retry number [attempt] (1 = the first retry). */
    fun delayMs(attempt: Int): Long {
        if (attempt <= 1) return firstMs
        val shift = min(attempt - 1, 20)
        return min(maxMs, firstMs shl shift)
    }
}
