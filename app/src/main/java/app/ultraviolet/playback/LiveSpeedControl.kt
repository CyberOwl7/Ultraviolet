package app.ultraviolet.playback

import android.os.SystemClock
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.LivePlaybackSpeedControl
import app.ultraviolet.twitch.playback.BufferPolicy
import app.ultraviolet.twitch.playback.CatchUp
import app.ultraviolet.twitch.playback.CatchUpDecision
import app.ultraviolet.twitch.playback.CatchUpState
import app.ultraviolet.twitch.playback.GovernorTuning
import app.ultraviolet.twitch.playback.LatencyFloor
import app.ultraviolet.twitch.playback.LatencyGovernor
import app.ultraviolet.twitch.playback.LatencyMode
import app.ultraviolet.twitch.playback.ProgramTimeDrift
import kotlin.math.abs
import app.ultraviolet.twitch.playback.ServerClock
import app.ultraviolet.twitch.playback.StreamTiming
import app.ultraviolet.twitch.playback.TargetChange
import app.ultraviolet.twitch.playback.TargetReason

/**
 * The player's live speed control: [LatencyGovernor] decides how far behind live to aim, [CatchUp] how fast to
 * play to get and stay there; this adapts both to Media3 (which calls it on its playback thread many times a second
 * while a live stream plays) and is the one place the service, the load control and the stats read the target from.
 *
 * Media3 measures the live offset with the phone's clock; [clock] says how far that is off from Twitch's, and the
 * difference is taken out before deciding (a fast phone clock would otherwise look like latency to chase).
 * [onFarBehind] runs (on the playback thread) when playback is so far behind that it should jump to live.
 * [log] gets the governor's decisions (the debug log). [tile]: a multi-view tile (a little more room).
 *
 * Media3's "target override" after a seek is ignored on purpose: the app has no rewind, and its own seeks (the
 * startup skip, jump to live) should never stop it from catching up.
 */
@UnstableApi
class LiveSpeedControl(
    private val clock: ServerClock,
    tile: Boolean = false,
    /**
     * Twitch's program-time jumps, for the debug report only ([driftMs]): Media3's live offset already follows them.
     * Its [ProgramTimeDrift.behindMs] (Twitch's times behind real time) does count, until the live edge is measured.
     * Taking them out of the latency counted them twice: a debug report read 6.96 s (offset 3.71 s, clock 1.6 s ahead,
     * drift -4.85 s) while the stream was at ~2.1 s, ahead of another device and of Twitch's own player; a tester's
     * read 120 s near live. It also moved "jump to live" that far closer to live (stalls after jumping).
     */
    private val drift: ProgramTimeDrift? = null,
    private val log: (String) -> Unit = {},
    private val onFarBehind: () -> Unit,
) : LivePlaybackSpeedControl {
    private val catchUp = CatchUp()
    private val remembers = !tile
    private val governor = LatencyGovernor(tile = tile) { change ->
        log(describe(change))
        if (change.reason in LEARNED) rememberLevel(change.atMs)
    }
    /** The kind of network in use (metered: mobile data); null until the service says. */
    private var metered: Boolean? = null
    /** The channel playing (its login), for LatencyMemory: what one channel needed isn't taken for the connection's. */
    private var channel: String? = null
    @Volatile var last: CatchUpDecision? = null
        private set
    @Volatile var stalls = 0
        private set
    /** Stalls that don't say anything about the connection (an ad break waited out on purpose): not counted. */
    @Volatile var ignoreStalls = false
    /** What plays is behind live on purpose (an ad break filled from the stream's recording): no catching up, no jumps. */
    @Volatile var hold = false
    /** Further behind live than the stream needs, to show the same moment as the others of the multi-view (StreamLineUp). */
    @Volatile var lineUpMs: Long? = null
        @Synchronized set(value) {
            if (field == value) return
            field = value
            syncTarget()
        }
    private var lastJumpAt = 0L

    /**
     * Media3's live offset minus the latency measured at the live edge (video buffered plus how late the newest
     * arrived, by each segment's own program time): recent samples, and their median [offsetErrorMs], which is how
     * far Media3's offset is ahead of the real latency. Media3 dates the media from program times carried across the
     * playlist, so Twitch's timestamp jumps can throw it off: debug reports read 23 s raw (after the clock) with the
     * stream at ~3 s. The clock error alone until there are samples.
     */
    private val offsetErrors = ArrayDeque<Pair<Long, Long>>()
    /** The errors of [offsetErrors], sorted: the window holds over a thousand, too many to sort again for each new one. */
    private val sortedErrors = ArrayList<Long>()
    @Volatile private var offsetErrorMs: Long? = null
    private var lastArrivalAt = Long.MIN_VALUE / 2
    /** See [onEdgeLoad]. */
    private var lastEdgeLoadAt = Long.MIN_VALUE / 2
    private var guessedEdgeLogged = false
    private var loggedOffMs: Long? = null

    @Synchronized
    fun configure(mode: LatencyMode, maxSpeed: Float) {
        catchUp.mode = mode
        catchUp.maxSpeed = maxSpeed
        governor.configure(mode, recall())
        syncTarget()
    }

    /** Settings › Playback: adapt to the connection, and the lowest latency allowed. */
    @Synchronized
    fun configureGovernor(adapt: Boolean, floor: LatencyFloor) {
        governor.setPreferences(adapt, floor, now())
        syncTarget()
    }

    /**
     * A new stream or a restart. [newSession]: another channel (or the first start): the governor starts over too,
     * from what LatencyMemory holds for [channel]; a reload of the same channel keeps what it learned.
     */
    @Synchronized
    fun reset(newSession: Boolean = true, channel: String? = this.channel) {
        catchUp.reset()
        this.channel = channel
        if (newSession) {
            governor.restart(recall())
            stalls = 0
        }
        syncTarget()
        last = null
        forgetOffset() // a new or reloaded stream: Media3 dates it afresh
    }

    /**
     * Drops the live-edge correction ([offsetErrorMs]): another copy of the stream (ad breaks) has its own timeline.
     * The clock error alone until new samples (none during a break: its arrivals aren't counted).
     */
    @Synchronized
    fun forgetOffset() {
        offsetErrors.clear()
        sortedErrors.clear()
        offsetErrorMs = null
        lastEdgeLoadAt = Long.MIN_VALUE / 2
        guessedEdgeLogged = false
        loggedOffMs = null
    }

    /**
     * The network in use (metered: mobile data). A change while a stream is set up moves the governor to what the new
     * network held before (or a step up); the level reached on the old one is kept for it.
     */
    @Synchronized
    fun onNetwork(metered: Boolean) {
        val old = this.metered
        if (old == metered) return
        if (old != null) rememberLevel(now())
        this.metered = metered
        if (old != null) {
            log("Network changed to ${if (metered) "mobile data" else "Wi-Fi"}")
            governor.onNetworkChange(recall(), now())
            catchUp.onSeek()
            syncTarget()
        }
    }

    private fun recall(): Long? = metered?.takeIf { remembers }?.let { LatencyMemory.recall(it, catchUp.mode, channel, now()) }

    private fun rememberLevel(nowMs: Long) {
        val m = metered ?: return
        if (remembers && governor.adapt) LatencyMemory.remember(m, governor.mode, channel, governor.levelMs, nowMs)
    }

    /** The latency aimed for now (Twitch's clock). */
    @Synchronized
    fun targetMs(): Long = maxOf(governor.targetMs(), lineUpMs ?: 0L)

    /** The latency this stream would aim for by itself ([targetMs] without [lineUpMs]). */
    @Synchronized
    fun ownTargetMs(): Long = governor.targetMs()

    @Synchronized
    fun floorMs(): Long = governor.floorMs()

    /** The most the target may rise to: Media3's live configuration gets it as the maximum offset. */
    @Synchronized
    fun maxTargetMs(): Long = maxOf(lineUpMs ?: 0L, governor.floorMs(), GovernorTuning.of(catchUp.mode).capMs)

    /** What the stats boxes show about the target. */
    @Synchronized
    fun targetInfo(): TargetInfo = TargetInfo(
        targetMs = governor.targetMs(),
        floorMs = governor.floorMs(),
        floorReason = governor.floorReason(),
        reason = governor.reason(),
        lastRaise = governor.lastRaise,
        nowMs = now(),
    )

    /**
     * A media playlist of the stream that plays (the raw text, before prefetch segments are added). During an ad
     * break its timing is the break's, so only the break flag counts then ([onAdBreak]).
     */
    @Synchronized
    fun observeMediaPlaylist(text: String, duringBreak: Boolean = false) {
        if (duringBreak) return
        val timing = StreamTiming.parse(text) ?: return
        governor.onTiming(timing, now())
        syncTarget()
    }

    @Synchronized
    fun onAdBreak(active: Boolean) {
        governor.onAdBreak(active, now())
        syncTarget()
    }

    @Synchronized
    fun onProxied(proxied: Boolean) {
        governor.onProxied(proxied, now())
        syncTarget()
    }

    /**
     * A segment of a low-latency stream that took at least half its own length to arrive: Twitch sent it as it was
     * made, so it came in at the live edge, whatever its timestamps say. When Twitch's own timestamps are far off
     * (after streamer reconnects: a report read 34 s with 3.4 s buffered, Media3 and Twitch agreeing), no arrival
     * can be timed ([onArrival] gets none or only ones too late to count), so [sampleOffsetError] goes by these.
     */
    @Synchronized
    fun onEdgeLoad() {
        lastEdgeLoadAt = now()
    }

    /** See LatencyGovernor.onArrival (Twitch's clock). */
    @Synchronized
    fun onArrival(lagMs: Long) {
        lastArrivalAt = now()
        governor.onArrival(lagMs, now())
        syncTarget()
    }

    /** About once a second: the bandwidth estimate against the bitrate of the quality that plays. */
    @Synchronized
    fun onThroughput(estimateBps: Long, bitrateBps: Long?) {
        governor.onThroughput(estimateBps, bitrateBps, now())
        syncTarget()
    }

    /** The player seeked (startup skip, a recovery jump): the buffer changed at once. */
    @Synchronized
    fun onSeek() {
        catchUp.onSeek()
    }

    /** See CatchUp.startupSkipMs; [rawLiveOffsetMs] as Media3 measures it (phone clock). */
    @Synchronized
    fun startupSkipMs(rawLiveOffsetMs: Long, bufferedMs: Long): Long =
        catchUp.startupSkipMs(latencyMs(rawLiveOffsetMs), bufferedMs)

    /** What a skip inside the buffer (LiveRecovery) has to leave buffered. */
    @Synchronized
    fun keepBufferedMs(): Long = catchUp.easeStopBufferMs()

    /** How much the load control waits for before playing (see BufferPolicy.startThresholdMs). */
    @Synchronized
    fun startThresholdMs(policy: BufferPolicy, afterRebuffer: Boolean): Long =
        policy.startThresholdMs(targetMs(), afterRebuffer, governor.edgeLagMs())

    /** The target in the phone's clock, as Media3 measures (for seeking to it). */
    fun targetPhoneMs(): Long = targetMs() + aheadMs()

    /**
     * Media3's live offset ahead of the real latency: as measured at the live edge, else the phone's clock error plus
     * how far Twitch's program times run behind real time (ProgramTimeDrift.behindMs).
     */
    fun aheadMs(): Long = offsetErrorMs ?: ((clock.deviceAheadMs ?: 0L) + (drift?.behindMs ?: 0L))

    /** The real latency for Media3's live offset [rawLiveOffsetMs] (see [offsetErrorMs]). */
    fun latencyMs(rawLiveOffsetMs: Long): Long = rawLiveOffsetMs - aheadMs()

    /** How far Twitch's timestamps put Media3's offset off, beyond the phone's clock (debug report); null: unknown. */
    fun timestampErrorMs(): Long? = offsetErrorMs?.let { it - (clock.deviceAheadMs ?: 0L) } ?: drift?.behindMs?.takeIf { it != 0L }

    /**
     * One [offsetErrors] sample, only while data arrives at the live edge (after a gap the buffer holds older video,
     * which says nothing about where live is; then the last estimate stands).
     */
    private fun sampleOffsetError(rawMs: Long, bufferedMs: Long, now: Long) {
        // Nearly empty: a stall coming, data not arriving (buffered + arrival delay would read too little).
        if (now - maxOf(lastArrivalAt, lastEdgeLoadAt) > EDGE_FRESH_MS || bufferedMs < MIN_SAMPLE_BUFFER_MS) return
        // No timed arrivals (Twitch's timestamps too far off to time any by): a typical delay instead, while
        // segments still come in at the live edge.
        val edgeLag = governor.edgeLagMs() ?: run {
            if (now - lastEdgeLoadAt > EDGE_FRESH_MS) return
            if (!guessedEdgeLogged) {
                guessedEdgeLogged = true
                log("No segment arrivals to time (Twitch's timestamps off): live edge from segments still arriving")
            }
            GUESSED_EDGE_LAG_MS
        }
        val sample = rawMs - (bufferedMs + edgeLag)
        offsetErrors.addLast(now to sample)
        val at = sortedErrors.binarySearch(sample)
        sortedErrors.add(if (at < 0) -at - 1 else at, sample)
        while (offsetErrors.isNotEmpty() && now - offsetErrors.first().first > OFFSET_WINDOW_MS) {
            sortedErrors.removeAt(sortedErrors.binarySearch(offsetErrors.removeFirst().second))
        }
        if (offsetErrors.size < MIN_OFFSET_SAMPLES) return
        val error = sortedErrors[sortedErrors.size / 2]
        offsetErrorMs = error
        val off = error - (clock.deviceAheadMs ?: 0L)
        val logged = loggedOffMs
        if (abs(off) >= LOG_OFF_MS && (logged == null || abs(off - logged) >= LOG_OFF_MS)) {
            loggedOffMs = off
            log("Media3's latency is off by %+.1f s (Twitch's timestamps): measured from the live edge instead".format(java.util.Locale.ROOT, off / 1000.0))
        }
    }

    /** The program-time drift for the media at Media3's live offset [rawLiveOffsetMs] (debug report only). */
    fun driftMs(rawLiveOffsetMs: Long): Long = drift?.driftAt(System.currentTimeMillis() - rawLiveOffsetMs) ?: 0L

    private fun now(): Long = SystemClock.elapsedRealtime()

    /** The catch-up follows the governor's target and headroom. */
    private fun syncTarget() {
        val target = targetMs()
        catchUp.target = target
        // Held further back, that much more is buffered.
        catchUp.headroomMs = governor.headroomMs() + target - governor.targetMs()
    }

    override fun setLiveConfiguration(liveConfiguration: MediaItem.LiveConfiguration) = Unit

    override fun setTargetLiveOffsetOverrideUs(liveOffsetUs: Long) = Unit

    @Synchronized
    override fun notifyRebuffer() {
        stalls++
        val now = now()
        if (!ignoreStalls) governor.onStall(now)
        catchUp.onStall(now)
        syncTarget()
    }

    @Synchronized
    override fun getAdjustedPlaybackSpeed(liveOffsetUs: Long, bufferedDurationUs: Long): Float {
        if (hold) return 1f
        val now = now()
        val bufferedMs = bufferedDurationUs / 1_000
        governor.onBuffer(bufferedMs, now)
        governor.update(now)
        syncTarget()
        if (liveOffsetUs != C.TIME_UNSET) sampleOffsetError(liveOffsetUs / 1_000, bufferedMs, now)
        val offsetMs = if (liveOffsetUs == C.TIME_UNSET) null else latencyMs(liveOffsetUs / 1_000)
        val d = catchUp.update(offsetMs, bufferedMs, now)
        last = d
        if (d.state == CatchUpState.FarBehind && now - lastJumpAt > JUMP_COOLDOWN_MS) {
            lastJumpAt = now
            onFarBehind()
        }
        return d.speed
    }

    /** In the phone's clock, as Media3 measures: the real target plus the clock error. */
    @Synchronized
    override fun getTargetLiveOffsetUs(): Long = (targetMs() + aheadMs()) * 1_000

    private fun describe(c: TargetChange): String {
        val verb = if (c.raised) "raised" else "lowered"
        return "Latency target $verb ${seconds(c.fromMs)} → ${seconds(c.toMs)} (${c.reason.name})"
    }

    companion object {
        private const val JUMP_COOLDOWN_MS = 30_000L
        /** Arrivals this recent mean data comes in at the live edge. */
        private const val EDGE_FRESH_MS = 5_000L
        private const val OFFSET_WINDOW_MS = 15_000L
        private const val MIN_OFFSET_SAMPLES = 5
        private const val MIN_SAMPLE_BUFFER_MS = 300L
        /** The delay assumed between the live edge and the newest data when none can be timed (see [onEdgeLoad]). */
        private const val GUESSED_EDGE_LAG_MS = 500L
        /** Logged when the timestamps put Media3 off by this much (and again when that changes by as much). */
        private const val LOG_OFF_MS = 1_500L
        /** Changes that say something about the connection (worth starting the next session from). */
        private val LEARNED = setOf(
            TargetReason.Stall, TargetReason.Arrivals, TargetReason.SlowConnection, TargetReason.ThinBuffer,
            TargetReason.Lowered, TargetReason.NetworkChange,
        )

        fun seconds(ms: Long): String = "%.2f s".format(java.util.Locale.ROOT, ms / 1_000.0)
    }
}

/** The latency target as the stats boxes show it. [nowMs]: elapsedRealtime when it was read (for "how long ago"). */
data class TargetInfo(
    val targetMs: Long,
    val floorMs: Long,
    val floorReason: TargetReason,
    val reason: TargetReason,
    val lastRaise: TargetChange?,
    val nowMs: Long,
) {
    /** The target is above the floor because something raised it (rather than where the session starts). */
    val raised: Boolean get() = targetMs > floorMs && lastRaise != null && reason != TargetReason.Start
}

/**
 * One player's handle on the shared [LiveSpeedControl]. During a seamless switch (StreamSwitcher) two players
 * exist for a few seconds; only the one on screen ([active]) steers the catch-up and counts stalls, the other one
 * (loading paused) gets 1x. The target is the same for both, so the incoming copy starts where the outgoing one
 * aims, and the catch-up state carries over the hand-over.
 */
@UnstableApi
class PlayerSpeedGate(private val shared: LiveSpeedControl, active: Boolean) : LivePlaybackSpeedControl {
    @Volatile var active: Boolean = active

    override fun setLiveConfiguration(liveConfiguration: MediaItem.LiveConfiguration) = shared.setLiveConfiguration(liveConfiguration)

    override fun setTargetLiveOffsetOverrideUs(liveOffsetUs: Long) = shared.setTargetLiveOffsetOverrideUs(liveOffsetUs)

    override fun notifyRebuffer() {
        if (active) shared.notifyRebuffer()
    }

    override fun getAdjustedPlaybackSpeed(liveOffsetUs: Long, bufferedDurationUs: Long): Float =
        if (active) shared.getAdjustedPlaybackSpeed(liveOffsetUs, bufferedDurationUs) else 1f

    override fun getTargetLiveOffsetUs(): Long = shared.targetLiveOffsetUs
}
