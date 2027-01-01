package app.ultraviolet.playback

import android.content.Context
import android.os.SystemClock
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.Timeline
import androidx.media3.common.TrackGroup
import androidx.media3.common.util.Clock
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.chunk.MediaChunk
import androidx.media3.exoplayer.source.chunk.MediaChunkIterator
import androidx.media3.exoplayer.trackselection.AdaptiveTrackSelection
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector
import androidx.media3.exoplayer.trackselection.ExoTrackSelection
import androidx.media3.exoplayer.trackselection.MappingTrackSelector
import androidx.media3.exoplayer.upstream.BandwidthMeter
import com.google.common.collect.ImmutableList

/**
 * Changes a live stream's quality without touching the sound: lurk on and off, a quality picked by hand, a limit for the
 * network or a small tile.
 *
 * To Media3 every one of those is another set of tracks, and for another set it empties the whole buffer, sound included,
 * and loads again: a gap. This selector always hands it all the qualities of the stream as one set, which never changes,
 * and tells its own selection ([SteadySelection]) which of them may be loaded now. The next segment then comes in the new
 * quality, and what is buffered plays out.
 *
 * Which ones may be loaded is still Media3's decision, from the same parameters as before (size, bitrate, screen).
 */
@UnstableApi
class SteadyTrackSelector private constructor(context: Context, private val wish: QualityWish) : DefaultTrackSelector(context, SteadyFactory(wish)) {
    constructor(context: Context) : this(context, QualityWish())

    override fun selectAllTracks(
        definitions: Array<ExoTrackSelection.Definition?>,
        mappedTrackInfo: MappingTrackSelector.MappedTrackInfo,
        rendererFormatSupports: Array<out Array<IntArray>>,
        rendererMixedMimeTypeAdaptationSupports: IntArray,
        params: Parameters,
    ) {
        val video = definitions.indices.filter { mappedTrackInfo.getRendererType(it) == C.TRACK_TYPE_VIDEO }
        // Without a quality picked by hand: Media3 puts that one back in afterwards.
        video.forEach { definitions[it] = null }
        super.selectAllTracks(definitions, mappedTrackInfo, rendererFormatSupports, rendererMixedMimeTypeAdaptationSupports, params)
        val all = arrayOfNulls<ExoTrackSelection.Definition>(definitions.size)
        super.selectAllTracks(all, mappedTrackInfo, rendererFormatSupports, rendererMixedMimeTypeAdaptationSupports, params.withoutLimits())
        wish.offered = video.associateWith { all[it] }
        wish.lowest = if (params.forceLowestBitrate) video.associateWith { definitions[it] } else emptyMap()
    }

    private fun Parameters.withoutLimits(): Parameters = buildUpon()
        .setMaxVideoSize(Int.MAX_VALUE, Int.MAX_VALUE)
        .setMaxVideoBitrate(Int.MAX_VALUE)
        .setForceHighestSupportedBitrate(false)
        .setForceLowestBitrate(false)
        .clearViewportSizeConstraints()
        // H.265 at the top and H.264 below it is one ladder.
        .setAllowVideoMixedMimeTypeAdaptiveness(true)
        .build()
}

/** Which qualities the player may load now: told by the selector to its selections, both on the playback thread. */
@UnstableApi
private class QualityWish {
    /** All the qualities, per video renderer. */
    var offered: Map<Int, ExoTrackSelection.Definition?> = emptyMap()
    /** The lowest one per video renderer while only that is wanted (lurking): it wins over a quality picked by hand. */
    var lowest: Map<Int, ExoTrackSelection.Definition?> = emptyMap()

    private var group: TrackGroup? = null
    private var tracks: Set<Int> = emptySet()
    /** Counts the changes of what may be loaded. */
    var version = 0
        private set

    fun set(definition: ExoTrackSelection.Definition) {
        val now = definition.tracks.toSet()
        if (definition.group == group && now == tracks) return
        group = definition.group
        tracks = now
        version++
    }

    /** The tracks of [of] that may be loaded; null: all. */
    fun allowed(of: TrackGroup): Set<Int>? = tracks.takeIf { group == of }
}

@UnstableApi
private class SteadyFactory(private val wish: QualityWish) : ExoTrackSelection.Factory {
    private val adaptive = object : AdaptiveTrackSelection.Factory() {
        override fun createAdaptiveTrackSelection(
            group: TrackGroup,
            tracks: IntArray,
            type: Int,
            bandwidthMeter: BandwidthMeter,
            adaptationCheckpoints: ImmutableList<AdaptiveTrackSelection.AdaptationCheckpoint>,
        ): AdaptiveTrackSelection = SteadySelection(group, tracks, type, bandwidthMeter, wish)
    }

    override fun createTrackSelections(
        definitions: Array<out ExoTrackSelection.Definition?>,
        bandwidthMeter: BandwidthMeter,
        mediaPeriodId: MediaSource.MediaPeriodId,
        timeline: Timeline,
    ): Array<ExoTrackSelection?> {
        val steady = Array(definitions.size) { i ->
            val wanted = definitions[i]?.let { wish.lowest[i] ?: it }
            val all = wish.offered[i]
            // (A quality that isn't among them, or none wanted at all: Media3's way.)
            if (wanted == null || all == null || all.group != wanted.group || !wanted.tracks.all { it in all.tracks }) return@Array wanted
            wish.set(wanted)
            all
        }
        return adaptive.createTrackSelections(steady, bandwidthMeter, mediaPeriodId, timeline)
    }
}

/**
 * All the qualities of a stream, of which only the allowed ones are loaded ([QualityWish]). Between those it adapts to the
 * connection like Media3's own.
 */
@UnstableApi
private class SteadySelection(
    group: TrackGroup,
    tracks: IntArray,
    type: Int,
    private val bandwidthMeter: BandwidthMeter,
    private val wish: QualityWish,
) : AdaptiveTrackSelection(
    group,
    tracks,
    type,
    bandwidthMeter,
    DEFAULT_MIN_DURATION_FOR_QUALITY_INCREASE_MS.toLong(),
    DEFAULT_MAX_DURATION_FOR_QUALITY_DECREASE_MS.toLong(),
    DEFAULT_MIN_DURATION_TO_RETAIN_AFTER_DISCARD_MS.toLong(),
    DEFAULT_MAX_WIDTH_TO_DISCARD,
    DEFAULT_MAX_HEIGHT_TO_DISCARD,
    DEFAULT_BANDWIDTH_FRACTION,
    DEFAULT_BUFFERED_FRACTION_TO_LIVE_EDGE_FOR_QUALITY_INCREASE,
    ImmutableList.of(),
    Clock.DEFAULT,
) {
    private var chosen = -1
    private var version = wish.version
    /** What may be loaded has changed, and no segment of the new choice was loaded yet. */
    private var changing = false

    override fun getSelectedIndex(): Int = if (chosen >= 0) chosen else super.getSelectedIndex()

    override fun updateSelectedTrack(
        playbackPositionUs: Long,
        bufferedDurationUs: Long,
        availableDurationUs: Long,
        queue: List<MediaChunk>,
        mediaChunkIterators: Array<MediaChunkIterator>,
    ) {
        super.updateSelectedTrack(playbackPositionUs, bufferedDurationUs, availableDurationUs, queue, mediaChunkIterators)
        noteChange()
        // Right after a change Media3 would stay with what it loaded last until the buffer is deep enough to go up.
        chosen = if (changing) best() else within(super.getSelectedIndex())
        if (changing && queue.lastOrNull()?.trackFormat == getFormat(chosen)) changing = false
    }

    /** Better quality wanted: what is buffered in the lower one is loaded again, from where there is time for it. */
    override fun evaluateQueueSize(playbackPositionUs: Long, queue: List<MediaChunk>): Int {
        noteChange()
        if (!changing || queue.isEmpty()) return super.evaluateQueueSize(playbackPositionUs, queue)
        val better = getFormat(best())
        val from = queue.indexOfFirst { it.trackFormat.height < better.height && it.startTimeUs - playbackPositionUs >= reloadAheadUs(it, better) }
        return if (from >= 0) from else queue.size
    }

    private fun noteChange() {
        if (version == wish.version) return
        version = wish.version
        changing = true
    }

    /** The best quality allowed that the connection holds. */
    private fun best(): Int {
        val holds = bandwidthMeter.bitrateEstimate * DEFAULT_BANDWIDTH_FRACTION
        return within((0 until length()).firstOrNull { getFormat(it).bitrate <= holds } ?: (length() - 1))
    }

    /** [index], or the next one below it that is allowed, or else the lowest one that is (0 is the best quality). */
    private fun within(index: Int): Int {
        val allowed = wish.allowed(trackGroup) ?: return index
        val now = SystemClock.elapsedRealtime()
        val usable = (0 until length()).filter { getIndexInTrackGroup(it) in allowed && !isTrackExcluded(it, now) }
        return usable.firstOrNull { it >= index } ?: usable.lastOrNull() ?: index
    }

    /** How far ahead of the playhead [chunk] has to be for loading it again as [better] in time, with room to spare. */
    private fun reloadAheadUs(chunk: MediaChunk, better: Format): Long {
        val seconds = (chunk.endTimeUs - chunk.startTimeUs) / 1e6
        val loadUs = seconds * better.bitrate / bandwidthMeter.bitrateEstimate.coerceAtLeast(1) * 1e6
        return RELOAD_MARGIN_US + (1.5 * loadUs).toLong()
    }

    private companion object {
        /** Media3 may wait for the next playlist (up to a segment's 2 s) before it loads on. */
        const val RELOAD_MARGIN_US = 2_500_000L
    }
}
