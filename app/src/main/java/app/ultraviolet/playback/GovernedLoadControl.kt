package app.ultraviolet.playback

import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.LoadControl
import androidx.media3.exoplayer.analytics.PlayerId
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.TrackGroupArray
import androidx.media3.exoplayer.trackselection.ExoTrackSelection
import androidx.media3.exoplayer.upstream.Allocator
import androidx.media3.common.Timeline
import app.ultraviolet.twitch.playback.BufferPolicy

/**
 * The playback service's load control: Media3's DefaultLoadControl with the sizes of [policy], except for when a
 * live stream may start or go on after a stall. Media3 waits for at most half the live target there (half a second
 * at Low latency, after a stall too); this waits for what [threshold] says (LiveSpeedControl →
 * BufferPolicy.startThresholdMs with LatencyGovernor's target): after a stall, the buffer the raised target is
 * meant to give. It does that by handing the delegate a live target twice the threshold (the delegate waits for
 * half the target, capped by its configured durations, which are at least as large).
 */
@UnstableApi
class GovernedLoadControl(
    private val policy: BufferPolicy,
    private val threshold: (afterRebuffer: Boolean) -> Long,
) : LoadControl {
    private val delegate: DefaultLoadControl = DefaultLoadControl.Builder()
        .setBufferDurationsMs(
            policy.minBufferMs, policy.maxBufferMs,
            policy.bufferForPlaybackMs, policy.bufferForPlaybackAfterRebufferMs,
        )
        .setBackBuffer(policy.backBufferMs, false)
        .setTargetBufferBytes(policy.targetBufferBytes)
        .setPrioritizeTimeOverSizeThresholds(false)
        .build()

    override fun shouldStartPlayback(parameters: LoadControl.Parameters): Boolean {
        if (parameters.targetLiveOffsetUs == C.TIME_UNSET) return delegate.shouldStartPlayback(parameters)
        val thresholdUs = threshold(parameters.rebuffering).coerceAtLeast(0) * 1_000
        return delegate.shouldStartPlayback(
            LoadControl.Parameters(
                parameters.playerId, parameters.timeline, parameters.mediaPeriodId, parameters.playbackPositionUs,
                parameters.bufferedDurationUs, parameters.playbackSpeed, parameters.playWhenReady,
                parameters.rebuffering, 2 * thresholdUs, parameters.lastRebufferRealtimeMs,
            ),
        )
    }

    override fun onPrepared(playerId: PlayerId) = delegate.onPrepared(playerId)

    override fun onTracksSelected(
        parameters: LoadControl.Parameters,
        trackGroups: TrackGroupArray,
        trackSelections: Array<out ExoTrackSelection?>,
    ) = delegate.onTracksSelected(parameters, trackGroups, trackSelections)

    override fun onStopped(playerId: PlayerId) = delegate.onStopped(playerId)

    override fun onReleased(playerId: PlayerId) = delegate.onReleased(playerId)

    override fun getAllocator(playerId: PlayerId): Allocator = delegate.getAllocator(playerId)

    override fun getBackBufferDurationUs(playerId: PlayerId): Long = delegate.getBackBufferDurationUs(playerId)

    override fun retainBackBufferFromKeyframe(playerId: PlayerId): Boolean = delegate.retainBackBufferFromKeyframe(playerId)

    override fun shouldContinueLoading(parameters: LoadControl.Parameters): Boolean = delegate.shouldContinueLoading(parameters)

    override fun shouldContinuePreloading(
        playerId: PlayerId,
        timeline: Timeline,
        mediaPeriodId: MediaSource.MediaPeriodId,
        bufferedDurationUs: Long,
    ): Boolean = delegate.shouldContinuePreloading(playerId, timeline, mediaPeriodId, bufferedDurationUs)
}
