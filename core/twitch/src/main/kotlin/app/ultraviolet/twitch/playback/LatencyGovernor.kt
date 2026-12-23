package app.ultraviolet.twitch.playback

import java.net.URI
import kotlin.math.roundToLong

/** The lowest latency the player may aim for (Settings › Player › Lowest latency). [Auto]: what the stream allows. */
enum class LatencyFloor(val ms: Long) {
    Auto(0),
    OneSecond(1_000),
    TwoSeconds(2_000),
    ThreeSeconds(3_000),
}

/**
 * What a live media playlist says about how close to live it can be played: the segment length, Twitch's prefetch
 * segments (`#EXT-X-TWITCH-PREFETCH`, its low-latency mode), and the standard low-latency HLS tags if a server sends
 * them (`#EXT-X-PART-INF:PART-TARGET`, `#EXT-X-SERVER-CONTROL:HOLD-BACK / PART-HOLD-BACK`; Twitch doesn't). Times in ms.
 */
data class StreamTiming(
    /** The longest of the last few segments; null when the playlist lists none. */
    val segmentMs: Long?,
    val prefetch: Boolean,
    val partTargetMs: Long? = null,
    val partHoldBackMs: Long? = null,
    val holdBackMs: Long? = null,
) {
    /**
     * The least latency this stream can be played at without running dry at every segment, before any measurement:
     * - parts (LL-HLS): the server's PART-HOLD-BACK, else three part durations (the spec's minimum);
     * - Twitch prefetch: half a segment. The segment being broadcast streams in as it is made, the first bytes about
     *   0.3-0.4 s after its start; each new segment is a new request (a round trip with nothing arriving) and the
     *   decoder wants a little in hand. For Twitch's 2 s segments that is 1 s;
     * - only complete segments: a whole segment (it has to be finished before it is listed) plus on average half a
     *   playlist refresh and the download, 1.75 segments: 3.5 s for 2 s segments. The server's HOLD-BACK if it says.
     * [lowLatency]: prefetch / parts are used (the Low latency setting); without, only complete segments play.
     */
    fun floorMs(lowLatency: Boolean): Long {
        val segment = segmentMs ?: DEFAULT_SEGMENT_MS
        return when {
            lowLatency && partTargetMs != null -> partHoldBackMs ?: (3 * partTargetMs)
            lowLatency && prefetch -> (segment / 2).coerceAtLeast(MIN_FLOOR_MS)
            else -> holdBackMs ?: (segment * 7 / 4)
        }
    }

    companion object {
        /** Twitch's segment length; assumed until a playlist says otherwise. */
        const val DEFAULT_SEGMENT_MS = 2_000L
        /** No stream is played closer than this, whatever its segments: decoding needs something in hand. */
        const val MIN_FLOOR_MS = 750L
        /** The last few segments decide the length (an old odd one at the head doesn't count). */
        private const val RECENT_SEGMENTS = 4

        private val PART_TARGET = Regex("""(?m)^#EXT-X-PART-INF:.*?PART-TARGET=([0-9.]+)""")
        private val PART_HOLD_BACK = Regex("""(?m)^#EXT-X-SERVER-CONTROL:.*?PART-HOLD-BACK=([0-9.]+)""")
        private val HOLD_BACK = Regex("""(?m)^#EXT-X-SERVER-CONTROL:(?:.*?,)?HOLD-BACK=([0-9.]+)""")

        /** Reads a media playlist; null for a master playlist. */
        fun parse(mediaPlaylist: String): StreamTiming? {
            if ("#EXT-X-STREAM-INF" in mediaPlaylist) return null
            val durations = segmentSeconds(mediaPlaylist).toList()
            // To a tenth of a second: 2.000 / 2.002 s segments are the same stream timing (no floor flapping).
            val segment = durations.takeLast(RECENT_SEGMENTS).maxOrNull()?.takeIf { it > 0 }?.let { (it * 10).roundToLong() * 100 }
            // Twitch rarely sends these tags; a substring check skips the regex passes when they're absent.
            val serverControl = "#EXT-X-SERVER-CONTROL" in mediaPlaylist
            fun seconds(regex: Regex, present: Boolean) =
                if (!present) null else regex.find(mediaPlaylist)?.groupValues?.get(1)?.toDoubleOrNull()?.let { (it * 1_000).roundToLong() }
            return StreamTiming(
                segmentMs = segment,
                prefetch = LowLatencyPlaylist.hasPrefetch(mediaPlaylist),
                partTargetMs = seconds(PART_TARGET, "#EXT-X-PART-INF" in mediaPlaylist),
                partHoldBackMs = seconds(PART_HOLD_BACK, serverControl),
                holdBackMs = seconds(HOLD_BACK, serverControl),
            )
        }

        /**
         * The stream comes through a third-party proxy rather than from Twitch (usher / its CDN): its playlists take
         * an extra hop. Unparseable URLs count as Twitch's.
         */
        fun isProxied(masterUrl: String): Boolean {
            val host = runCatching { URI(masterUrl).host }.getOrNull()?.lowercase() ?: return false
            return TWITCH_HOSTS.none { host == it || host.endsWith(".$it") }
        }

        private val TWITCH_HOSTS = listOf("ttvnw.net", "twitch.tv", "jtvnw.net")
    }
}

/** Why the latency target is where it is. */
enum class TargetReason {
    /** The session's starting point: a step above the floor, lowered once it has proved stall-free. */
    Start,
    /** The session started where an earlier one on the same kind of network settled. */
    Remembered,
    /** Moved to another kind of network (Wi-Fi ⇄ mobile data) while playing. */
    NetworkChange,
    /** Playback ran out of buffer. */
    Stall,
    /** Segments arrived later than the target leaves room for (uneven delivery). */
    Arrivals,
    /** The connection is slower than the quality's bitrate. */
    SlowConnection,
    /** The buffer ran almost empty more than once without stalling. */
    ThinBuffer,
    /** Lowered again after a stretch without trouble. */
    Lowered,
    /** The channel has Twitch's low latency off (only complete segments). */
    NoLowLatency,
    /** An ad break: its segments come without prefetch (from an ad-free copy, or Twitch's own ads). */
    AdBreak,
    /** The stream comes through a proxy. */
    Proxy,
    /** A multi-view tile (several players share the connection). */
    MultiView,
    /** The user's "Lowest latency" setting. */
    UserFloor,
    /** The stream's segment / part timing. */
    Stream,
}

/** A change of the target: from [fromMs] to [toMs] at [atMs] (the caller's clock). */
data class TargetChange(val fromMs: Long, val toMs: Long, val reason: TargetReason, val atMs: Long) {
    val raised: Boolean get() = toMs > fromMs
}

/** How the governor works in one [LatencyMode] (see [LatencyGovernor]). Times in ms. */
data class GovernorTuning(
    /** A new session starts this far above the floor and has to earn the floor. */
    val startMarginMs: Long,
    val stepUpMs: Long,
    val stepDownMs: Long,
    /** Raises stop here (a floor above it still wins). */
    val capMs: Long,
    /** Lowered one step after this long without trouble; doubles each time a lowered target fails. */
    val cleanPeriodMs: Long,
    val maxCleanPeriodMs: Long,
    /** Room on top of the latest segment arrival seen, for the decoder and the next request's round trip. */
    val arrivalSafetyMs: Long,
    /** A buffer under this while playing counts as a near-stall. */
    val thinBufferMs: Long,
) {
    companion object {
        fun of(mode: LatencyMode): GovernorTuning = when (mode) {
            LatencyMode.Low -> GovernorTuning(
                startMarginMs = 500, stepUpMs = 500, stepDownMs = 250, capMs = 5_000,
                cleanPeriodMs = 120_000, maxCleanPeriodMs = 960_000, arrivalSafetyMs = 400, thinBufferMs = 100,
            )
            LatencyMode.Normal -> GovernorTuning(
                startMarginMs = 0, stepUpMs = 1_000, stepDownMs = 500, capMs = 10_000,
                cleanPeriodMs = 240_000, maxCleanPeriodMs = 960_000, arrivalSafetyMs = 1_000, thinBufferMs = 400,
            )
        }
    }
}

/**
 * Decides how far behind live the player aims (the latency target), per session, so that playback doesn't stall:
 * close to live when the stream and the connection allow it, further out as soon as they show they don't.
 *
 * **Floor** (never below, whatever happens): the most of
 * - the stream's own [StreamTiming.floorMs] (half a segment with Twitch's prefetch, 1.75 segments without, the
 *   LL-HLS hold-back if a server gives one),
 * - during an ad break the no-prefetch floor (prefetch is off around ads, so only complete segments play),
 * - +[PROXY_EXTRA_MS] through a proxy, +[TILE_EXTRA_MS] for a multi-view tile,
 * - the user's [LatencyFloor].
 *
 * **Adaptive level** (with [adapt] on), starting [GovernorTuning.startMarginMs] above the floor:
 * - a stall raises it one step from the current target (two within [REPEAT_WINDOW_MS]: two steps);
 * - a segment that arrives later than the target minus [GovernorTuning.arrivalSafetyMs] (measured: how long after
 *   its end a segment requested at the live edge finished loading) raises it to cover that, at once;
 * - the connection measured slower than [SLOW_RATIO] x the quality's bitrate for [SLOW_FOR_MS] raises it one step
 *   (under [TIGHT_RATIO] x it isn't lowered either);
 * - the buffer almost empty ([GovernorTuning.thinBufferMs]) twice within [REPEAT_WINDOW_MS] raises it one step;
 * - all raises stop at [GovernorTuning.capMs]; non-stall raises at most every [MIN_RAISE_INTERVAL_MS];
 * - after [GovernorTuning.cleanPeriodMs] without any of that, it comes down one (smaller) step, but never below what
 *   the arrivals of the last [ARRIVAL_WINDOW_MS] need and not while the connection is tight; if trouble comes back
 *   within a clean period after a step down, the next step down waits twice as long (up to the maximum).
 *
 * The target is max(floor, level). With [adapt] off, only the floor and the mode's own target count.
 *
 * Pure and clock-free (the caller passes the time); not thread-safe (LiveSpeedControl serialises calls).
 */
class LatencyGovernor(
    mode: LatencyMode = LatencyMode.Low,
    /** A multi-view tile: several players share the connection and the decoder. */
    private val tile: Boolean = false,
    /** Called for every change of the target (for the debug log). */
    private val onChange: (TargetChange) -> Unit = {},
) {
    var mode: LatencyMode = mode
        private set
    private var tuning = GovernorTuning.of(mode)

    /** Adapt to the connection (Settings › Player); off: the floor and the mode's target only. */
    var adapt: Boolean = true
        private set
    var userFloor: LatencyFloor = LatencyFloor.Auto
        private set

    private var timing: StreamTiming? = null
    private var adBreak = false
    private var proxied = false

    /** The adaptive level (the target before the floor applies): what a session learned about the connection. */
    var levelMs = 0L
        private set
    private var targetMs = 0L
    private var lastReason = TargetReason.Start
    /** The last time the target went up, and why. */
    var lastRaise: TargetChange? = null
        private set
    private var lastStallAtMs: Long? = null
    private var lastIncidentAtMs: Long? = null
    private var lastRaiseAtMs: Long? = null
    private var lastStepDownAtMs: Long? = null
    /** Until then, trouble means the last step down was one too many. */
    private var probationUntilMs: Long? = null
    /** Started from a remembered level: on probation from the first [update] (restart has no clock). */
    private var probationPending = false
    private var cleanPeriodMs = tuning.cleanPeriodMs
    private var thin = false
    private val thinAt = ArrayDeque<Long>()
    private var slowSinceMs: Long? = null
    private var tight = false
    private val arrivals = ArrayDeque<Pair<Long, Long>>()
    /** See [edgeLagMs]: worked out when an arrival comes, as it is asked for many times a second. */
    private var edgeLagMs: Long? = null

    init {
        restart()
    }

    /** Another latency mode: everything starts over ([rememberedMs]: see [restart]). */
    fun configure(mode: LatencyMode, rememberedMs: Long? = null) {
        if (mode == this.mode) return
        this.mode = mode
        tuning = GovernorTuning.of(mode)
        restart(rememberedMs)
    }

    /** The settings: adapting on/off and the lowest latency allowed. */
    fun setPreferences(adapt: Boolean, floor: LatencyFloor, nowMs: Long) {
        if (adapt == this.adapt && floor == userFloor) return
        val adaptChanged = adapt != this.adapt
        this.adapt = adapt
        userFloor = floor
        if (adaptChanged) levelMs = startLevel()
        refresh(nowMs, if (floor.ms > 0) TargetReason.UserFloor else TargetReason.Start)
    }

    /**
     * A new stream (another channel, or another mode): back to the starting point. The ad break and proxy flags
     * stay: they describe the situation, and the caller keeps them up to date.
     *
     * [rememberedMs]: the level an earlier session on the same kind of network settled at (see [levelMs]). The new
     * session starts there instead of a step above the floor: lower when that connection proved it holds less (no
     * 4-minute climb down again), higher when it needed more (no stall to find that out again). It is on probation
     * for one clean period, like a step down, and never starts below the floor or above the cap.
     */
    fun restart(rememberedMs: Long? = null) {
        timing = null
        lastRaise = null
        lastStallAtMs = null
        lastIncidentAtMs = null
        lastRaiseAtMs = null
        lastStepDownAtMs = null
        probationUntilMs = null
        cleanPeriodMs = tuning.cleanPeriodMs
        forgetMeasurements()
        val remembered = rememberedMs?.takeIf { adapt && it > 0 }
        levelMs = remembered?.let { roundUp(it).coerceIn(lowestLevel(), maxOf(tuning.capMs, lowestLevel())) } ?: startLevel()
        probationPending = remembered != null
        targetMs = computeTarget()
        lastReason = if (remembered != null) TargetReason.Remembered else TargetReason.Start
    }

    /**
     * Moved to another kind of network while playing. What was measured on the old one (arrivals, throughput, near
     * stalls) no longer says anything. [rememberedMs]: where this kind of network settled before; without it, one
     * step up from the current level, since a handover usually costs a moment of nothing arriving.
     */
    fun onNetworkChange(rememberedMs: Long?, nowMs: Long) {
        forgetMeasurements()
        if (!adapt) return
        val remembered = rememberedMs?.takeIf { it > 0 }?.let(::roundUp)
        when {
            remembered == null -> raise(raiseBase() + tuning.stepUpMs, TargetReason.NetworkChange, nowMs)
            remembered > levelMs -> raise(remembered, TargetReason.NetworkChange, nowMs)
            else -> {
                levelMs = maxOf(remembered, lowestLevel())
                lastStepDownAtMs = nowMs
                probationUntilMs = nowMs + cleanPeriodMs
                refresh(nowMs, TargetReason.NetworkChange)
            }
        }
    }

    /** What was measured of the connection: arrivals, throughput, near stalls. */
    private fun forgetMeasurements() {
        arrivals.clear()
        edgeLagMs = null
        thinAt.clear()
        thin = false
        slowSinceMs = null
        tight = false
    }

    private fun startLevel(): Long =
        if (adapt) lowestLevel() + tuning.startMarginMs else mode.targetMs

    private fun lowestLevel(): Long = persistentFloorMs().coerceAtLeast(mode.targetMs)

    /** The latency to aim for now. */
    fun targetMs(): Long = targetMs

    /** Why the target is where it is (the last change's reason, or the floor's when the floor decides). */
    fun reason(): TargetReason = lastReason

    fun floorMs(): Long = maxOf(persistentFloorMs(), temporaryFloorMs())

    /** What decides the floor right now. */
    fun floorReason(): TargetReason {
        val temporary = temporaryFloorMs()
        if (temporary > persistentFloorMs()) return TargetReason.AdBreak
        val structural = structuralFloorMs()
        return when {
            userFloor.ms > structural + extrasMs() -> TargetReason.UserFloor
            tile -> TargetReason.MultiView
            proxied -> TargetReason.Proxy
            lowLatency && timing?.let { !it.prefetch && it.partTargetMs == null } == true -> TargetReason.NoLowLatency
            else -> TargetReason.Stream
        }
    }

    /**
     * The typical delay between a moment of the stream and its data arriving here (the median of the recent
     * arrivals), or null before there are enough (or for a stream without prefetch, whose segments are only
     * requested once complete).
     */
    fun edgeLagMs(): Long? = edgeLagMs

    /** How much is buffered when playing exactly at the target: the target minus the delivery delay. */
    fun headroomMs(): Long = (targetMs - (edgeLagMs() ?: (targetMs / 3))).coerceAtLeast(0)

    /** A media playlist of the stream that plays (not during an ad break: then its timing is the break's). */
    fun onTiming(timing: StreamTiming, nowMs: Long) {
        if (timing == this.timing) return
        this.timing = timing
        refresh(nowMs, if (!timing.prefetch && timing.partTargetMs == null) TargetReason.NoLowLatency else TargetReason.Stream)
    }

    /** An ad break began or ended. */
    fun onAdBreak(active: Boolean, nowMs: Long) {
        if (active == adBreak) return
        adBreak = active
        refresh(nowMs, TargetReason.AdBreak)
    }

    fun onProxied(proxied: Boolean, nowMs: Long) {
        if (proxied == this.proxied) return
        this.proxied = proxied
        refresh(nowMs, TargetReason.Proxy)
    }

    /** Playback ran out of buffer at [nowMs] (Media3's rebuffer). */
    fun onStall(nowMs: Long) {
        val repeat = lastStallAtMs?.let { nowMs - it <= REPEAT_WINDOW_MS } == true
        lastStallAtMs = nowMs
        thinAt.clear()
        incident(nowMs)
        if (!adapt) return
        val steps = if (repeat) 2 else 1
        raise(raiseBase() + steps * tuning.stepUpMs, TargetReason.Stall, nowMs)
    }

    /**
     * A segment requested before it was complete (at the live edge) finished loading [lagMs] after its end, in the
     * stream's own time. The latency has to be at least that, plus room for the next request.
     */
    fun onArrival(lagMs: Long, nowMs: Long) {
        if (lagMs !in MIN_LAG_MS..MAX_LAG_MS) return
        arrivals.addLast(nowMs to lagMs.coerceAtLeast(0))
        while (arrivals.size > MAX_ARRIVALS || (arrivals.isNotEmpty() && nowMs - arrivals.first().first > ARRIVAL_WINDOW_MS)) arrivals.removeFirst()
        edgeLagMs = if (arrivals.size < MIN_ARRIVALS) null else arrivals.map { it.second }.sorted().let { it[it.size / 2] }
        if (!adapt) return
        val needed = arrivalsNeedMs(nowMs)
        if (needed > targetMs) {
            incident(nowMs)
            raise(needed, TargetReason.Arrivals, nowMs)
        }
    }

    /**
     * The connection's measured throughput ([estimateBps], see LiveBandwidth) against the bitrate of the quality
     * that plays ([bitrateBps]); called about once a second.
     */
    fun onThroughput(estimateBps: Long, bitrateBps: Long?, nowMs: Long) {
        if (bitrateBps == null || bitrateBps <= 0 || estimateBps <= 0) {
            slowSinceMs = null
            tight = false
            return
        }
        tight = estimateBps < bitrateBps * TIGHT_RATIO
        if (estimateBps >= bitrateBps * SLOW_RATIO) {
            slowSinceMs = null
            return
        }
        val since = slowSinceMs ?: nowMs.also { slowSinceMs = it }
        if (nowMs - since >= SLOW_FOR_MS && adapt && raiseAllowed(nowMs)) {
            slowSinceMs = nowMs
            incident(nowMs)
            raise(raiseBase() + tuning.stepUpMs, TargetReason.SlowConnection, nowMs)
        }
    }

    /** The buffer while playing (Media3 asks for the speed many times a second). */
    fun onBuffer(bufferedMs: Long, nowMs: Long) {
        if (thin) {
            if (bufferedMs > 2 * tuning.thinBufferMs) thin = false
            return
        }
        if (bufferedMs >= tuning.thinBufferMs) return
        thin = true
        while (thinAt.isNotEmpty() && nowMs - thinAt.first() > REPEAT_WINDOW_MS) thinAt.removeFirst()
        thinAt.addLast(nowMs)
        if (thinAt.size >= THIN_EPISODES) {
            thinAt.clear()
            incident(nowMs)
            if (adapt && raiseAllowed(nowMs)) raise(raiseBase() + tuning.stepUpMs, TargetReason.ThinBuffer, nowMs)
        }
    }

    /** Called regularly while playing: lowers the target after a clean stretch. */
    fun update(nowMs: Long) {
        if (!adapt || tight) return
        val since = listOfNotNull(lastIncidentAtMs, lastRaiseAtMs, lastStepDownAtMs).maxOrNull()
        if (since == null) {
            // Nothing happened yet in this session: the clean period counts from now.
            lastStepDownAtMs = nowMs
            if (probationPending) probationUntilMs = nowMs + cleanPeriodMs
            probationPending = false
            return
        }
        if (nowMs - since < cleanPeriodMs) return
        val lowest = maxOf(mode.targetMs, persistentFloorMs(), arrivalsNeedMs(nowMs))
        lastStepDownAtMs = nowMs
        if (levelMs <= lowest) return
        levelMs = maxOf(levelMs - tuning.stepDownMs, lowest)
        probationUntilMs = nowMs + cleanPeriodMs
        refresh(nowMs, TargetReason.Lowered)
    }

    private fun incident(nowMs: Long) {
        // Trouble soon after a step down: that step was one too many, so the next one waits longer.
        val probation = probationUntilMs
        if (probation != null && nowMs < probation) {
            cleanPeriodMs = (cleanPeriodMs * 2).coerceAtMost(tuning.maxCleanPeriodMs)
        }
        probationUntilMs = null
        lastIncidentAtMs = nowMs
    }

    private fun raiseAllowed(nowMs: Long): Boolean = lastRaiseAtMs?.let { nowMs - it >= MIN_RAISE_INTERVAL_MS } != false

    /** Raises start from the target as it is (an ad break's temporary floor aside). */
    private fun raiseBase(): Long = maxOf(levelMs, persistentFloorMs())

    private fun raise(toMs: Long, reason: TargetReason, nowMs: Long) {
        val level = roundUp(toMs).coerceAtMost(tuning.capMs)
        if (level <= levelMs) return
        levelMs = level
        lastRaiseAtMs = nowMs
        refresh(nowMs, reason)
    }

    private fun refresh(nowMs: Long, reason: TargetReason) {
        val old = targetMs
        val new = computeTarget()
        if (new == old) return
        targetMs = new
        lastReason = reason
        val change = TargetChange(old, new, reason, nowMs)
        if (change.raised) lastRaise = change
        onChange(change)
    }

    private fun computeTarget(): Long = maxOf(floorMs(), if (adapt) levelMs else mode.targetMs)

    private val lowLatency: Boolean get() = mode == LatencyMode.Low

    private fun structuralFloorMs(): Long = timing?.floorMs(lowLatency) ?: StreamTiming(null, prefetch = true).floorMs(lowLatency)

    private fun extrasMs(): Long = (if (proxied) PROXY_EXTRA_MS else 0) + (if (tile) TILE_EXTRA_MS else 0)

    /** The floor that holds for the whole session. */
    private fun persistentFloorMs(): Long = maxOf(structuralFloorMs() + extrasMs(), userFloor.ms)

    /** Only while an ad break lasts: complete segments only. */
    private fun temporaryFloorMs(): Long =
        if (adBreak) (timing ?: StreamTiming(null, prefetch = false)).copy(prefetch = false, partTargetMs = null).floorMs(lowLatency) + extrasMs() else 0

    /** What the arrivals of the last [ARRIVAL_WINDOW_MS] need: the latest one plus the safety room. */
    private fun arrivalsNeedMs(nowMs: Long): Long {
        val latest = arrivals.filter { nowMs - it.first <= ARRIVAL_WINDOW_MS }.maxOfOrNull { it.second } ?: return 0
        return roundUp(latest + tuning.arrivalSafetyMs)
    }

    private fun roundUp(ms: Long): Long = (ms + ROUND_MS - 1) / ROUND_MS * ROUND_MS

    companion object {
        const val PROXY_EXTRA_MS = 500L
        const val TILE_EXTRA_MS = 500L
        /** Two stalls (or near-stalls) this close together count double. */
        const val REPEAT_WINDOW_MS = 60_000L
        const val MIN_RAISE_INTERVAL_MS = 30_000L
        const val SLOW_FOR_MS = 5_000L
        /**
         * Throughput under this multiple of the quality's bitrate (Twitch's BANDWIDTH, close to its real rate) for
         * [SLOW_FOR_MS]: the connection can't keep up. LiveBandwidth only lowers its estimate for downloads slower
         * than real time, so this doesn't fire on segments that merely arrive at the pace they're broadcast.
         */
        const val SLOW_RATIO = 0.8
        /** Throughput under this multiple of the bitrate: too tight to lower the target. */
        const val TIGHT_RATIO = 1.2
        const val THIN_EPISODES = 2
        const val ARRIVAL_WINDOW_MS = 120_000L
        const val MAX_ARRIVALS = 64
        const val MIN_ARRIVALS = 3
        /** Arrival lags outside this range are measuring errors (a wrong clock, a retried download). */
        const val MIN_LAG_MS = -1_000L
        const val MAX_LAG_MS = 10_000L
        /** Targets are multiples of this. */
        const val ROUND_MS = 250L

        /**
         * How long after its end (stream time, [segmentEndProgramMs]) a segment finished loading, if it was requested
         * before it was complete ([requestedAtMs] < its end: loaded at the live edge, as it was made); null for a
         * segment that was already complete when requested (its timing says nothing about the live edge). All times
         * in the stream's clock (the phone's corrected by ServerClock).
         */
        fun arrivalLagMs(segmentEndProgramMs: Long, requestedAtMs: Long, completedAtMs: Long): Long? =
            if (requestedAtMs >= segmentEndProgramMs) null else completedAtMs - segmentEndProgramMs
    }
}

/**
 * Where to seek in a live window to play [targetMs] behind live: a position in the window (ms from its start), or
 * null if the window has no times. [nowMs] and [windowStartMs] in the same clock (Media3's Window:
 * getCurrentUnixTimeMs / windowStartTimeMs, i.e. the phone's clock, so [targetMs] must include its error).
 * Never past the end of what the playlist lists ([durationMs]).
 */
object LiveSeek {
    fun positionMs(nowMs: Long, windowStartMs: Long?, durationMs: Long?, targetMs: Long): Long? {
        if (windowStartMs == null) return null
        val position = nowMs - windowStartMs - targetMs
        val end = durationMs?.takeIf { it > 0 } ?: return position.coerceAtLeast(0)
        return position.coerceIn(0, end)
    }
}
