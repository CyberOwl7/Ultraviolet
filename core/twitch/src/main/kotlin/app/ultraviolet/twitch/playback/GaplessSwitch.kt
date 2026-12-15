package app.ultraviolet.twitch.playback

import app.ultraviolet.twitch.catching
import app.ultraviolet.twitch.orElse
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * One of the two players during a whole-stream switch, in the stream's own time: the
 * `#EXT-X-PROGRAM-DATE-TIME` of the moment at its playhead (epoch ms). Both copies of a Twitch stream (the main
 * one and an ad-free backup) carry the same times for the same moment, which is what lines them up.
 */
data class SwitchSide(
    /** It can play from where it is (Media3's STATE_READY). */
    val ready: Boolean,
    /** It is actually playing (for the outgoing player: the picture on screen moves). */
    val playing: Boolean = false,
    /** The moment at the playhead; null when the playlists carry no times. */
    val programMs: Long? = null,
    /** The moment up to which it has loaded. */
    val bufferedToMs: Long? = null,
    /** It gave up (an error, or it stopped). */
    val failed: Boolean = false,
) {
    val bufferedAheadMs: Long? get() = if (programMs != null && bufferedToMs != null) bufferedToMs - programMs else null
}

/** What to do next during a switch (see [GaplessSwitch.next]). */
sealed interface SwitchStep {
    /** Nothing yet: the incoming player is still loading. */
    data object Wait : SwitchStep

    /** Move the (paused) incoming player to the moment [programMs], inside what it has loaded. */
    data class Seek(val programMs: Long) : SwitchStep

    /**
     * Hand the screen and the sound over in [delayMs] (0 = now): that's when the outgoing player reaches the
     * incoming one's position. [jumpMs] is how far the picture visibly jumps (+ forward, - back; 0 = seamless).
     */
    data class Swap(val delayMs: Long, val jumpMs: Long) : SwitchStep

    /** Give up on the seamless switch and switch the old way (reload in place). */
    data class Abandon(val reason: String) : SwitchStep
}

/**
 * The decisions of a seamless switch between two copies of the same live stream (the main stream and an ad-free
 * backup, either way). A second player loads the other copy in the background, paused and silent, while the first
 * keeps playing; it is moved to a moment just ahead of what's on screen, and once the first player gets there the
 * picture and sound are handed over. No rebuffer, no frozen frame, no jump if the copies line up.
 *
 * - The incoming player fails, or isn't ready within [TIMEOUT_MS]: [SwitchStep.Abandon] (the old reload in place).
 * - The outgoing player doesn't move (a stall, a break waited out, paused): nothing to keep in step with, swap now.
 * - No program times: nothing to line up by, swap now (the incoming one starts at the latency target).
 * - The incoming player is ahead by at most [ARM_MAX_MS]: swap when the outgoing one gets there. Further ahead
 *   (the outgoing player is far behind live): swap now; the forward jump is one the latency recovery would make.
 *   Never closer to live than the latency target, though: an incoming player past `maxProgramMs` (the moment that
 *   is exactly the target behind live) is first moved back to it.
 * - Behind: seek it to [LEAD_MS] ahead of the outgoing playhead once it has loaded that far plus a margin (half of
 *   what the outgoing player has buffered ahead, [MIN_AHEAD_FLOOR_MS]..[MIN_AHEAD_CAP_MS], so it doesn't stall
 *   right after the swap). If the copy it loads lags and that can't be had within [PATIENCE_MS], take the best
 *   it has: a short jump back rather than a rebuffer.
 *
 * Pure and clock-free; [StreamSwitcher] drives it.
 */
object GaplessSwitch {
    const val TIMEOUT_MS = 12_000L
    const val PATIENCE_MS = 6_000L
    const val LEAD_MS = 500L
    const val ARM_MAX_MS = 1_500L
    const val MIN_AHEAD_FLOOR_MS = 250L
    const val MIN_AHEAD_CAP_MS = 1_500L
    /** A seek this close to where it already is isn't worth it. */
    const val SEEK_TOLERANCE_MS = 100L

    /**
     * [elapsedMs] since the switch began; [speed]: the outgoing player's playback speed (catch-up); [maxProgramMs]:
     * the latest moment playback may be at (live minus the latency target), null when unknown.
     */
    fun next(
        elapsedMs: Long,
        outgoing: SwitchSide,
        incoming: SwitchSide,
        speed: Float = 1f,
        maxProgramMs: Long? = null,
    ): SwitchStep {
        if (incoming.failed) return SwitchStep.Abandon("the new player failed")
        if (!incoming.ready) return if (elapsedMs >= TIMEOUT_MS) SwitchStep.Abandon("not ready in time") else SwitchStep.Wait
        if (!outgoing.playing || outgoing.failed) return SwitchStep.Swap(0, jumpMs = 0)
        val o = outgoing.programMs
        val i = incoming.programMs
        if (o == null || i == null) return SwitchStep.Swap(0, jumpMs = 0)
        val gap = i - o
        // A forward jump would land closer to live than the target: to the target first (inside what it loaded,
        // or loading it again: it's paused, nothing shows).
        if (gap > ARM_MAX_MS && maxProgramMs != null && i - maxProgramMs > SEEK_TOLERANCE_MS) {
            return SwitchStep.Seek(maxOf(maxProgramMs, o + LEAD_MS))
        }
        if (gap >= 0) {
            return if (gap <= ARM_MAX_MS) SwitchStep.Swap((gap / speed.coerceAtLeast(0.5f)).toLong(), jumpMs = 0)
            else SwitchStep.Swap(0, jumpMs = gap)
        }
        val minAhead = minAheadMs(outgoing)
        val bufferedTo = incoming.bufferedToMs ?: i
        val target = o + LEAD_MS
        if (bufferedTo - target >= minAhead) return SwitchStep.Seek(target)
        if (elapsedMs < PATIENCE_MS) return SwitchStep.Wait
        // The copy it loads lags behind: as close as it gets, then a short jump back.
        val best = bufferedTo - minAhead
        return if (best - i > SEEK_TOLERANCE_MS) SwitchStep.Seek(best) else SwitchStep.Swap(0, jumpMs = gap)
    }

    /** How much the incoming player must have loaded past the switch point not to stall right after it. */
    fun minAheadMs(outgoing: SwitchSide): Long =
        ((outgoing.bufferedAheadMs ?: 0L) / 2).coerceIn(MIN_AHEAD_FLOOR_MS, MIN_AHEAD_CAP_MS)
}

/**
 * Runs whole-stream switches with [GaplessSwitch]: one at a time, a new one replaces one in progress. [P] is the
 * player type ([Ops] adapts the real players; tests use fakes). Runs on [scope]'s (main) thread, as the players do.
 */
class StreamSwitcher<P : Any>(
    private val scope: CoroutineScope,
    private val ops: Ops<P>,
    private val clock: () -> Long,
    private val tickMs: Long = TICK_MS,
) {
    interface Ops<P> {
        /** The playing player plays [url] already (e.g. a switch back that came before the switch was done). */
        fun plays(url: String): Boolean

        /** Whether the playing player is in a state to be switched seamlessly (else: [inPlace]). */
        fun canSwitchSeamlessly(): Boolean

        /** A new player for [url], loading paused and silent, without the screen. */
        fun prepare(url: String): P

        /** The player on screen now. */
        fun outgoing(): SwitchSide

        fun side(player: P): SwitchSide

        /** Its playback speed (live catch-up), to time the hand-over. */
        fun speed(): Float

        /** The latest moment (program time) playback may be at: live minus the latency target; null if unknown. */
        fun maxProgramMs(): Long? = null

        fun seek(player: P, programMs: Long)

        /** [player] takes over the screen, the sound and the media session; the old one is released. */
        fun handOver(player: P, jumpMs: Long)

        /** Throws a prepared [player] away. */
        fun discard(player: P)

        /** The old way: load [url] into the playing player (a short rebuffer, the last frame held). */
        fun inPlace(url: String)

        fun log(message: String)
    }

    private var job: Job? = null
    private var incoming: P? = null

    /** A switch is under way (two players exist). */
    val switching: Boolean get() = incoming != null

    /**
     * Switches the stream to the copy at [url]: seamlessly if possible, else [fallback] (by default the old switch,
     * in place). [force]: even when the playing player plays [url] already (a reload: a fresh token, the master
     * playlist restricted differently, e.g. audio only). Returns whether a seamless switch started.
     */
    fun switchTo(url: String, force: Boolean = false, fallback: (String) -> Unit = ops::inPlace): Boolean {
        cancel()
        if (!force && ops.plays(url)) return false
        if (!ops.canSwitchSeamlessly()) {
            fallback(url)
            return false
        }
        val player = catching {
            ops.prepare(url)
        }.orElse { e ->
            ops.log("Couldn't start a second player (${e.javaClass.simpleName}): switching in place")
            fallback(url)
            return false
        }
        incoming = player
        val started = clock()
        job = scope.launch {
            while (true) {
                delay(tickMs)
                val step = GaplessSwitch.next(clock() - started, ops.outgoing(), ops.side(player), ops.speed(), ops.maxProgramMs())
                when (step) {
                    SwitchStep.Wait -> Unit
                    is SwitchStep.Seek -> ops.seek(player, step.programMs)
                    is SwitchStep.Swap -> {
                        if (step.delayMs > 0) {
                            delay(step.delayMs)
                            // Still good after the wait? Otherwise decide again.
                            val now = ops.side(player)
                            if (!now.ready || now.failed) continue
                        }
                        incoming = null
                        job = null
                        ops.handOver(player, step.jumpMs)
                        return@launch
                    }
                    is SwitchStep.Abandon -> {
                        ops.log("Seamless switch abandoned (${step.reason}): switching in place")
                        incoming = null
                        job = null
                        ops.discard(player)
                        fallback(url)
                        return@launch
                    }
                }
            }
        }
        return true
    }

    /** Stops a switch under way and throws its second player away (the playing one is left alone). */
    fun cancel() {
        job?.cancel()
        job = null
        incoming?.let(ops::discard)
        incoming = null
    }

    companion object {
        const val TICK_MS = 100L
    }
}
