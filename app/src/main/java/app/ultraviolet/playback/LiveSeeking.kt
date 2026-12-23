package app.ultraviolet.playback

import android.os.SystemClock
import androidx.core.net.toUri
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.source.LoadEventInfo
import androidx.media3.exoplayer.source.MediaLoadData
import app.ultraviolet.twitch.playback.LatencyGovernor
import app.ultraviolet.twitch.playback.LiveSeek
import app.ultraviolet.twitch.playback.ProgramTimeDrift

/**
 * Stopped with its stream kept (leaving the app or closing the PiP window set to stop, the multi-view's Stop, the
 * data saver): whoever stopped it starts it again, nothing else may (an ad break ending, a backup copy found, the
 * network coming back).
 */
internal val Player.stoppedOnPurpose: Boolean
    get() = mediaItemCount > 0 && playbackState == Player.STATE_IDLE && playerError == null

/** The master playlist an item plays; the request metadata's when the rest didn't survive the hand-over to the service. */
internal val MediaItem.streamUrl: String?
    get() = (localConfiguration?.uri ?: requestMetadata.mediaUri)?.toString()

/** The same item (channel, metadata) playing the stream at [url]: another copy, or a fresh link. */
internal fun MediaItem.withUrl(url: String): MediaItem = buildUpon()
    .setUri(url)
    .setRequestMetadata(requestMetadata.buildUpon().setMediaUri(url.toUri()).build())
    .build()

/**
 * Seeks a live stream to [targetPhoneMs] behind live (the latency target in the phone's clock, see
 * LiveSpeedControl.targetPhoneMs), instead of Media3's default position: that one comes from the target the media
 * item was set up with, which is stale once LatencyGovernor raised it, so "jump to live" would land closer to live
 * than the target and run into the next stall. Without program times: the default position.
 */
fun Player.seekToLatency(targetPhoneMs: Long) {
    val timeline = currentTimeline
    if (timeline.isEmpty) {
        seekToDefaultPosition()
        return
    }
    val window = timeline.getWindow(currentMediaItemIndex, Timeline.Window())
    val position = if (window.isLive()) {
        LiveSeek.positionMs(
            nowMs = window.currentUnixTimeMs,
            windowStartMs = window.windowStartTimeMs.takeIf { it != C.TIME_UNSET },
            durationMs = window.durationMs.takeIf { it != C.TIME_UNSET },
            targetMs = targetPhoneMs,
        )
    } else {
        null
    }
    if (position == null) seekToDefaultPosition() else seekTo(position)
}

/** How much video or sound a finished load brought, in ms; null when it wasn't a media segment with times. */
@UnstableApi
internal fun MediaLoadData.mediaMs(): Long? =
    if (dataType == C.DATA_TYPE_MEDIA && mediaStartTimeMs != C.TIME_UNSET && mediaEndTimeMs != C.TIME_UNSET) mediaEndTimeMs - mediaStartTimeMs else null

/**
 * How long after its end (in Twitch's clock) a media segment loaded at the live edge finished arriving (see
 * LatencyGovernor.arrivalLagMs), from Media3's load event; null when it can't be told or doesn't apply.
 * [deviceAheadMs]: how far the phone's clock is ahead of Twitch's (ServerClock).
 */
@UnstableApi
fun arrivalLagMs(
    eventTime: AnalyticsListener.EventTime,
    load: LoadEventInfo,
    data: MediaLoadData,
    deviceAheadMs: Long,
    programTimes: ProgramTimeDrift? = null,
): Long? {
    if (data.dataType != C.DATA_TYPE_MEDIA || data.mediaEndTimeMs == C.TIME_UNSET) return null
    val timeline = eventTime.timeline
    if (timeline.isEmpty || eventTime.windowIndex >= timeline.windowCount) return null
    val completedMs = System.currentTimeMillis() - (SystemClock.elapsedRealtime() - eventTime.realtimeMs) - deviceAheadMs
    // Twitch's own time for the segment when the playlist had it: Media3's is off after a streamer reconnect.
    // Twitch's own times can run behind real time (ProgramTimeDrift.behindMs): the media is that much newer.
    val behindMs = programTimes?.behindMs ?: 0L
    programTimes?.endOf(load.dataSpec.uri.toString())?.let { return LatencyGovernor.arrivalLagMs(it + behindMs, completedMs - load.loadDurationMs, completedMs) }
    val window = timeline.getWindow(eventTime.windowIndex, Timeline.Window())
    if (window.windowStartTimeMs == C.TIME_UNSET) return null
    // Media times are in the period; the window (whose start has a program time) begins this far into it.
    val endProgramMs = window.windowStartTimeMs + data.mediaEndTimeMs - window.positionInFirstPeriodMs
    return LatencyGovernor.arrivalLagMs(endProgramMs + behindMs, completedMs - load.loadDurationMs, completedMs)
}
