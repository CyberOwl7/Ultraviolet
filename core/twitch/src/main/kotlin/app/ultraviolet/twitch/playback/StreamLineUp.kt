package app.ultraviolet.twitch.playback

import kotlin.math.abs

/**
 * Lining up the multi-view's streams of one event: how far behind live each has to play so that all show the same
 * moment. Pure; the view model measures and seeks (MultiViewModel), LiveSpeedControl holds each stream at its place.
 *
 * Every stream's latency to its broadcaster is known, so without more all play equally far behind live. What isn't
 * known is how late a broadcaster shows the event (someone reacting to a feed is seconds behind it): that is the
 * viewer's [Stream.delayMs], set by eye.
 */
object StreamLineUp {
    /**
     * [ownMs]: the latency the stream aims for by itself (LatencyGovernor), the least it can hold. [delayMs]: how much
     * later than the others it should play (negative: earlier). [capMs]: the furthest behind live it can play.
     */
    data class Stream(val login: String, val ownMs: Long, val delayMs: Long = 0, val capMs: Long = MAX_BEHIND_MS)

    /** The latency for each: as close to live as the slowest allows, never closer than any stream's own. */
    fun aims(streams: List<Stream>): Map<String, Long> {
        val base = streams.maxOfOrNull { it.ownMs - it.delayMs } ?: return emptyMap()
        return streams.associate { it.login to (base + it.delayMs).coerceIn(it.ownMs, maxOf(it.ownMs, it.capMs)) }
    }

    /** Whether every stream reaches its place with [streams]' delays, or one ends at what it can hold ([Stream.capMs]). */
    fun reachable(streams: List<Stream>): Boolean {
        val base = streams.maxOfOrNull { it.ownMs - it.delayMs } ?: return true
        return streams.all { base + it.delayMs <= maxOf(it.ownMs, it.capMs) }
    }

    /** [delays] with [login]'s moved by [byMs], as steps of [STEP_MS] within [MAX_DELAY_MS]; none is left out as 0. */
    fun nudged(delays: Map<String, Long>, login: String, byMs: Long): Map<String, Long> {
        val now = ((delays[login] ?: 0L) + byMs).coerceIn(-MAX_DELAY_MS, MAX_DELAY_MS)
        val step = Math.round(now / STEP_MS.toDouble()) * STEP_MS
        return if (step == 0L) delays - login else delays + (login to step)
    }

    /** How far behind live a stream may play when its playlist holds [windowMs]: some of it stays loadable behind. */
    fun cap(windowMs: Long?): Long = if (windowMs == null) MAX_BEHIND_MS else (windowMs - WINDOW_MARGIN_MS).coerceIn(0, MAX_BEHIND_MS)

    const val STEP_MS = 500L
    const val MAX_DELAY_MS = 12_000L
    /** Within what a tile buffers (BufferPolicy.TILE): further back, the measured latency would go wrong. */
    const val MAX_BEHIND_MS = 14_000L
    private const val WINDOW_MARGIN_MS = 6_000L
}

/**
 * Whether a stream should jump to its place or let the speed take it there (which is smooth, but takes 10 to 20 s for
 * each second). Jumping costs a moment of loading, so only after the viewer changed something ([expect]) or when it
 * stays more than a second off.
 */
class LineUpJumps {
    private val waiting = mutableSetOf<String>()
    private val off = mutableMapOf<String, Int>()
    private val jumpedAt = mutableMapOf<String, Long>()

    /** Something changed for [logins]: each jumps at its next measurement unless it is as good as there. */
    fun expect(logins: Collection<String>) {
        waiting += logins
    }

    fun forget(login: String) {
        waiting -= login
        off -= login
        jumpedAt -= login
    }

    /** [offMs]: its latency minus where it should be; null while it isn't measured (starting, an ad break). */
    fun check(login: String, offMs: Long?, nowMs: Long): Boolean {
        if (offMs == null) {
            off -= login
            return false
        }
        val jump = if (waiting.remove(login)) {
            abs(offMs) > CLOSE_MS
        } else {
            val seen = if (abs(offMs) > FAR_MS) (off[login] ?: 0) + 1 else 0
            off[login] = seen
            seen >= CHECKS && jumpedAt[login].let { it == null || nowMs - it >= COOLDOWN_MS }
        }
        if (jump) {
            off -= login
            jumpedAt[login] = nowMs
        }
        return jump
    }

    private companion object {
        const val CLOSE_MS = 400L
        const val FAR_MS = 1_000L
        const val CHECKS = 2
        const val COOLDOWN_MS = 10_000L
    }
}
