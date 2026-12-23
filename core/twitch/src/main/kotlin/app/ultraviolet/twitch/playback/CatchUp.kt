package app.ultraviolet.twitch.playback

/**
 * How close to live the player tries to stay, and how eagerly it gets back there. Times in ms.
 *
 * [targetMs]: the lowest latency aimed for; LatencyGovernor sets the actual target from it (never lower).
 * [startCatchUpMs]/[stopCatchUpMs]: start playing faster this far behind the target, stop once within the second.
 * [fullSpeedBehindMs]: this far behind the target the maximum catch-up speed is used; closer, proportionally less.
 * [startHoldBackMs]/[stopHoldBackMs]: closer to live than the target by the first, play a little slower until within
 * the second (so a raised target turns into real buffer without waiting for a stall).
 * [minBufferToSpeedUpMs]: never play faster with less buffered. [easeStartBufferMs]/[easeStopBufferMs]: play a
 * little slower below the first (the emptier, the slower), back to normal above the second. These three are the
 * least; with more headroom at the target (CatchUp.headroomMs) they grow with it.
 * [stallCooldownMs]: no catching up for this long after a stall (the buffer it waited for is what keeps it going).
 */
enum class LatencyMode(
    val targetMs: Long,
    val startCatchUpMs: Long,
    val stopCatchUpMs: Long,
    val fullSpeedBehindMs: Long,
    val startHoldBackMs: Long,
    val stopHoldBackMs: Long,
    val minBufferToSpeedUpMs: Long,
    val easeStartBufferMs: Long,
    val easeStopBufferMs: Long,
    val stallCooldownMs: Long,
) {
    /**
     * Twitch's low-latency mode: as close to live as the connection allows. With the prefetch segments
     * (LowLatencyPlaylist) Twitch hands out video about 0.3-0.5 s after it happens, so 1 s behind the broadcaster is
     * the least it ever aims for; LatencyGovernor starts a little above and moves it out when the connection can't
     * hold it. The buffer is only half a second or so at 1 s, hence the small thresholds.
     */
    Low(
        targetMs = 1_000, startCatchUpMs = 200, stopCatchUpMs = 60, fullSpeedBehindMs = 1_500,
        startHoldBackMs = 200, stopHoldBackMs = 50, minBufferToSpeedUpMs = 350,
        easeStartBufferMs = 150, easeStopBufferMs = 300, stallCooldownMs = 10_000,
    ),
    /** A bigger cushion against slow networks: fewer stalls, more delay. */
    Normal(
        targetMs = 6_000, startCatchUpMs = 1_500, stopCatchUpMs = 300, fullSpeedBehindMs = 6_000,
        startHoldBackMs = 750, stopHoldBackMs = 200, minBufferToSpeedUpMs = 1_500,
        easeStartBufferMs = 700, easeStopBufferMs = 1_800, stallCooldownMs = 20_000,
    ),
}

/** What the player is doing at this moment. */
enum class CatchUpState {
    /** Playing at normal speed, close enough to the target. */
    Steady,
    /** Behind the target: playing faster (the further behind, the faster, up to the maximum) until it's back. */
    CatchingUp,
    /** The buffer is nearly empty (or emptying fast): playing a little slower so a network dip doesn't stall it. */
    Easing,
    /** Closer to live than the target (it was raised): playing a little slower to build up the buffer it wants. */
    HoldingBack,
    /** So far behind that catching up would take minutes: better jump to live. */
    FarBehind,
}

/** [speed] is the speed to play at now; [desiredSpeed] where it is heading (they differ while it ramps). */
data class CatchUpDecision(
    val speed: Float,
    val state: CatchUpState,
    val targetMs: Long,
    val behindTargetMs: Long?,
    val desiredSpeed: Float = speed,
)

/**
 * Decides the playback speed of a live stream from how far it is from the latency target and how much is buffered.
 * The target itself comes from LatencyGovernor ([target]); this only steers towards it, from both sides.
 *
 * Stepless: while catching up, the speed is proportional to the distance from the target (from just above 1x up
 * to [maxSpeed] at [LatencyMode.fullSpeedBehindMs]); closer to live than the target, a little slower in proportion
 * (down to [MIN_EASE_SPEED]); and while the buffer runs thin, or is falling towards empty, slower in proportion to how
 * empty it is. The speed glides there rather than jumping: it is a multiple of [SPEED_QUANTUM], changes at most every
 * [MIN_CHANGE_INTERVAL_MS] and by at most [MAX_RISE]/[MAX_FALL] at a time, because every change re-tunes the audio
 * time-stretcher, and a stream of tiny changes would be heard. Starting and stopping have hysteresis. It never speeds
 * up on a thin buffer (that would only run it dry and stall), never right after a stall ([LatencyMode.stallCooldownMs]),
 * and never past the target (faster than 1x at or ahead of it drops to 1x at once).
 *
 * The buffer thresholds grow with [headroomMs] (what is buffered when playing at the target): a raised target is
 * there to give the buffer room, and catching up shouldn't eat it.
 *
 * Pure and clock-free: callers pass the time in.
 */
class CatchUp(
    var mode: LatencyMode = LatencyMode.Low,
    /** The fastest it plays to catch up; 1 turns catching up off. */
    var maxSpeed: Float = DEFAULT_MAX_SPEED,
) {
    /** The latency to aim for (LatencyGovernor); null: the mode's own target. */
    var target: Long? = null

    /** What is buffered when playing at the target (the target minus the delivery delay); null: unknown. */
    var headroomMs: Long? = null

    private var speed = 1f
    private var lastChangeAtMs = Long.MIN_VALUE
    private var catching = false
    private var holding = false
    private var easing = false
    private var cooldownUntilMs = Long.MIN_VALUE
    private val samples = ArrayDeque<Pair<Long, Long>>()

    /** The latency aimed for right now. */
    fun targetMs(): Long = target ?: mode.targetMs

    /** A new stream (or the user jumped to live): forget the current state (the target stays the governor's). */
    fun reset() {
        speed = 1f
        lastChangeAtMs = Long.MIN_VALUE
        catching = false
        holding = false
        easing = false
        cooldownUntilMs = Long.MIN_VALUE
        samples.clear()
    }

    /** Playback ran out of buffer at [nowMs]: back to normal speed, and no catching up for a while. */
    fun onStall(nowMs: Long) {
        catching = false
        speed = 1f
        lastChangeAtMs = nowMs
        cooldownUntilMs = nowMs + mode.stallCooldownMs
        samples.clear()
    }

    /** The player seeked (a skip, a jump): the buffer changed at once, which is no trend. */
    fun onSeek() {
        samples.clear()
    }

    /** Catching up is paused after a stall until then. */
    fun coolingDown(nowMs: Long): Boolean = nowMs < cooldownUntilMs

    /** Below this buffer it starts to play slower. */
    fun easeStartBufferMs(): Long = maxOf(mode.easeStartBufferMs, (headroomMs ?: 0) / 4)

    /** Above this it plays normally again (and what a skip inside the buffer leaves). */
    fun easeStopBufferMs(): Long = maxOf(mode.easeStopBufferMs, (headroomMs ?: 0) / 2)

    /** Never faster with less buffered. */
    fun minBufferToSpeedUpMs(): Long = maxOf(mode.minBufferToSpeedUpMs, (headroomMs ?: 0) / 2)

    /**
     * [liveOffsetMs]: how far playback is behind the broadcaster (null when unknown), already corrected for the
     * device clock. [bufferedMs]: media buffered ahead of the playhead.
     */
    fun update(liveOffsetMs: Long?, bufferedMs: Long, nowMs: Long): CatchUpDecision {
        val m = mode
        val target = targetMs()
        if (liveOffsetMs == null) {
            catching = false
            holding = false
            easing = false
            speed = 1f
            return CatchUpDecision(1f, CatchUpState.Steady, target, null)
        }
        val behind = liveOffsetMs - target
        // Where the buffer will be in a moment if it keeps going the way it went over the last couple of seconds.
        val predicted = predictBuffer(bufferedMs, nowMs)
        val easeStart = easeStartBufferMs()
        // Hysteresis: start and stop at different distances / buffer levels.
        easing = bufferedMs < (if (easing) easeStopBufferMs() else easeStart) || predicted < easeStart
        catching = if (catching) behind > m.stopCatchUpMs else behind > m.startCatchUpMs
        holding = if (holding) -behind > m.stopHoldBackMs else -behind > m.startHoldBackMs
        val desired = desiredSpeed(behind, bufferedMs, minOf(bufferedMs, predicted.coerceAtLeast(0)), nowMs)
        glide(desired, behind, bufferedMs, nowMs)
        val state = when {
            behind > FAR_BEHIND_MS -> CatchUpState.FarBehind
            speed > 1f -> CatchUpState.CatchingUp
            speed < 1f && (easing || !holding) -> CatchUpState.Easing
            speed < 1f -> CatchUpState.HoldingBack
            else -> CatchUpState.Steady
        }
        return CatchUpDecision(speed, state, target, behind, desired)
    }

    /** The speed it would like to play at right now, before gliding. */
    private fun desiredSpeed(behind: Long, bufferedMs: Long, lowestSoonMs: Long, nowMs: Long): Float {
        val m = mode
        if (easing) {
            // The emptier the buffer (or soon to be), the slower: 0 -> MIN_EASE_SPEED; never quite 1 while easing.
            val emptiness = (1f - lowestSoonMs.toFloat() / easeStopBufferMs()).coerceIn(0f, 1f)
            return (1f - (1f - MIN_EASE_SPEED) * emptiness).coerceAtMost(1f - SPEED_QUANTUM)
        }
        if (holding && !catching) {
            // Closer to live than the target: slower in proportion to the distance, gently.
            val span = (m.fullSpeedBehindMs - m.stopHoldBackMs).coerceAtLeast(1)
            val fraction = ((-behind - m.stopHoldBackMs).toFloat() / span).coerceIn(0f, 1f)
            return (1f - (1f - MIN_EASE_SPEED) * fraction).coerceIn(MIN_EASE_SPEED, 1f - MIN_CATCH_UP)
        }
        if (!catching || maxSpeed <= 1f || coolingDown(nowMs)) return 1f
        val minBuffer = minBufferToSpeedUpMs()
        if (bufferedMs < minBuffer) return 1f
        val span = (m.fullSpeedBehindMs - m.stopCatchUpMs).coerceAtLeast(1)
        val fraction = ((behind - m.stopCatchUpMs).toFloat() / span).coerceIn(0f, 1f)
        // Just above the minimum buffer, don't use the full speed yet: it would drain what's left.
        val bufferRoom = (bufferedMs.toFloat() / (2 * minBuffer)).coerceIn(0.5f, 1f)
        val proportional = 1f + (maxSpeed - 1f) * fraction * bufferRoom
        // A maximum below the least catch-up step (the setting goes in hundredths: 1.01) is used as it is; an
        // empty range would throw, on the player's thread, every time playback falls behind.
        return proportional.coerceIn(minOf(1f + MIN_CATCH_UP, maxSpeed), maxSpeed)
    }

    /** Moves [speed] towards [desired] in small, spaced-out steps (see the class comment). */
    private fun glide(desired: Float, behind: Long, bufferedMs: Long, nowMs: Long) {
        val target = quantize(desired)
        if (target == speed) return
        // Faster than normal on a buffer that can't take it, or already at the target: back to (at most) normal now.
        val urgent = speed > 1f && target < speed && (bufferedMs < minBufferToSpeedUpMs() || behind <= 0)
        if (!urgent && lastChangeAtMs != Long.MIN_VALUE && nowMs - lastChangeAtMs < MIN_CHANGE_INTERVAL_MS) return
        speed = when {
            urgent -> minOf(target, 1f)
            target > speed -> quantize(minOf(target, speed + MAX_RISE))
            else -> quantize(maxOf(target, speed - MAX_FALL))
        }
        lastChangeAtMs = nowMs
    }

    /**
     * The buffer [TREND_MS] from now if it keeps changing as it did over the last [TREND_MS] (only a fall counts).
     * Over a whole segment's time the saw-tooth of segment downloads cancels out, so this sees a real trend: a
     * connection that falls behind the stream.
     */
    private fun predictBuffer(bufferedMs: Long, nowMs: Long): Long {
        val last = samples.lastOrNull()
        if (last == null || nowMs - last.first >= TREND_SAMPLE_MS) samples.addLast(nowMs to bufferedMs)
        while (samples.size > 1 && nowMs - samples.first().first > TREND_MS + TREND_SAMPLE_MS) samples.removeFirst()
        val oldest = samples.first()
        val span = nowMs - oldest.first
        if (span < TREND_MS * 3 / 4) return bufferedMs
        val fall = oldest.second - bufferedMs
        if (fall <= 0) return bufferedMs
        return bufferedMs - fall * TREND_MS / span
    }

    /**
     * Right after a stream starts, how far to skip ahead within what's already buffered to land on the target,
     * or 0. The player starts at the beginning of a segment (up to 2 s before the target), and catching up 2 s at
     * 1.1x would take 20 s; a skip inside the buffer is instant and needs no reload. Never closer than the target,
     * and it keeps [easeStopBufferMs] buffered.
     */
    fun startupSkipMs(liveOffsetMs: Long?, bufferedMs: Long): Long {
        val behind = (liveOffsetMs ?: return 0) - targetMs()
        if (behind <= mode.startCatchUpMs) return 0
        // Keep enough buffer after the skip not to stall straight away.
        return behind.coerceAtMost(bufferedMs - easeStopBufferMs()).coerceAtLeast(0)
    }

    companion object {
        /** Further behind than this, catching up would take minutes: jump instead. */
        const val FAR_BEHIND_MS = 60_000L

        /** The setting's range: 1 (never faster) to 1.5. */
        const val MAX_SPEED_LIMIT = 1.5f
        const val DEFAULT_MAX_SPEED = 1.15f
        /** The slowest it plays on an almost empty buffer (or to hold back towards a raised target). */
        const val MIN_EASE_SPEED = 0.95f

        /** Speeds are multiples of this (1.00, 1.01, ...): finer changes can't be heard but each one costs. */
        const val SPEED_QUANTUM = 0.01f
        /** The least speed-up worth doing; slower than this, catching up would take forever. */
        const val MIN_CATCH_UP = 0.02f
        const val MIN_CHANGE_INTERVAL_MS = 500L
        const val MAX_RISE = 0.05f
        const val MAX_FALL = 0.10f
        /** The buffer trend is measured over (and projected by) one Twitch segment's time. */
        const val TREND_MS = 2_000L
        const val TREND_SAMPLE_MS = 250L

        /** Rounded to [SPEED_QUANTUM] (hundredths), as the same Float a literal like 1.15f is. */
        fun quantize(speed: Float): Float = Math.round(speed * 100f) / 100f
    }
}
