package app.ultraviolet.twitch.playback

/** What [StallWatchdog] wants done about a player that should play but doesn't. */
enum class StallAction {
    None,
    /**
     * Media is buffered but the player doesn't move (TwitchAdSolutions' PlayerBufferingFix case: mixing streams
     * around an ad break left the renderers waiting): seek to where it stands. Cheapest fix; nothing is skipped.
     */
    Nudge,
    /** Nothing arrives: seek to the latency target, where the playlist has fresh segments. */
    JumpToLive,
    /** A fix a moment ago didn't hold (or it waited far too long): reload the stream. */
    Restart,
}

/**
 * Tells a frozen live player apart from a slow one, and picks the smallest fix that should unstick it. Fed every
 * [CHECK_MS] with what the player says ([check]); pure and clock-free (callers pass the time in).
 *
 * - **Stuck with media buffered** (at least [STUCK_BUFFER_MS] ahead of the playhead, not moving for [NUDGE_AFTER_MS]):
 *   [StallAction.Nudge]. A player with media should be playing within a frame or two, so this needn't wait long.
 * - **Starving** (nothing new arrives for [JUMP_AFTER_MS]): [StallAction.JumpToLive].
 * - **Loading slowly** (the buffered end still moves forward): that is a slow connection, which the latency
 *   governor answers by raising the target; jumping would only throw away what has arrived. Waited out up to
 *   [SLOW_LIMIT_MS], then [StallAction.Restart].
 * - A fix within [ESCALATE_MS] of the previous one means that one didn't hold: the next step up (a nudge becomes a
 *   jump to live, anything else a restart); no two fixes closer than [MIN_REPEAT_MS].
 */
class StallWatchdog {
    private var lastPosition = Long.MIN_VALUE
    private var lastBufferedEnd = Long.MIN_VALUE
    private var frozenSince: Long? = null
    private var starvingSince: Long? = null
    private var lastFixAt: Long? = null
    private var lastFix = StallAction.None

    /**
     * [shouldPlay]: the user wants it playing and nothing holds it on purpose (a paused ad break, the end).
     * [positionMs]/[bufferedPositionMs]: the playhead and the end of what's buffered, in the player's timeline.
     */
    fun check(shouldPlay: Boolean, isPlaying: Boolean, positionMs: Long, bufferedPositionMs: Long, nowMs: Long): StallAction {
        val moved = positionMs != lastPosition
        val arrived = bufferedPositionMs > lastBufferedEnd
        lastPosition = positionMs
        lastBufferedEnd = bufferedPositionMs
        if (!shouldPlay || isPlaying || moved) {
            frozenSince = null
            starvingSince = null
            return StallAction.None
        }
        val since = frozenSince ?: nowMs.also { frozenSince = it }
        if (arrived) starvingSince = null else if (starvingSince == null) starvingSince = nowMs
        val frozenFor = nowMs - since
        val starvingFor = starvingSince?.let { nowMs - it } ?: 0
        val ahead = bufferedPositionMs - positionMs
        val wanted = when {
            ahead >= STUCK_BUFFER_MS && frozenFor >= NUDGE_AFTER_MS -> StallAction.Nudge
            starvingFor >= JUMP_AFTER_MS -> StallAction.JumpToLive
            frozenFor >= SLOW_LIMIT_MS -> StallAction.Restart
            else -> return StallAction.None
        }
        val last = lastFixAt
        if (last != null && nowMs - last < MIN_REPEAT_MS) return StallAction.None
        val action = when {
            last == null || nowMs - last >= ESCALATE_MS -> wanted
            lastFix == StallAction.Nudge && wanted == StallAction.Nudge -> StallAction.JumpToLive
            else -> StallAction.Restart
        }
        lastFixAt = nowMs
        lastFix = action
        frozenSince = null
        starvingSince = null
        return action
    }

    /** A new stream, or the user moved the playhead: start over. */
    fun reset() {
        lastPosition = Long.MIN_VALUE
        lastBufferedEnd = Long.MIN_VALUE
        frozenSince = null
        starvingSince = null
    }

    companion object {
        const val CHECK_MS = 500L
        const val STUCK_BUFFER_MS = 1_000L
        const val NUDGE_AFTER_MS = 2_000L
        const val JUMP_AFTER_MS = 5_000L
        const val SLOW_LIMIT_MS = 15_000L
        const val MIN_REPEAT_MS = 6_000L
        const val ESCALATE_MS = 30_000L
    }
}
