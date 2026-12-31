package app.ultraviolet.playback

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.view.Surface
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.Renderer
import androidx.media3.exoplayer.mediacodec.MediaCodecInfo
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import androidx.media3.exoplayer.metadata.MetadataOutput
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector
import androidx.media3.exoplayer.trackselection.ExoTrackSelection
import androidx.media3.exoplayer.trackselection.MappingTrackSelector
import androidx.media3.exoplayer.video.MediaCodecVideoRenderer
import androidx.media3.exoplayer.video.VideoRendererEventListener
import java.util.ArrayList

/**
 * When a player's video needn't be decoded: nothing has shown it (no surface) for [restAfterMs] of play. The wait keeps
 * the decoder through the short gaps between two surfaces (the channel screen into the mini player, a turn), where
 * starting a new one would show as a black moment. 0: from the start, for a player that never shows its picture.
 */
class UnseenPicture(private val restAfterMs: Long) {
    private var shown = false
    private var unseenSince: Long? = null

    /** Nobody sees the picture: no decoder until something shows it. */
    var resting = restAfterMs <= 0
        private set

    /** The player got a surface ([shown]), or lost it. */
    fun onOutput(shown: Boolean) {
        this.shown = shown
        unseenSince = null
        if (shown) resting = false else if (restAfterMs <= 0) resting = true
    }

    /** A look at [nowMs] while it plays: true once, when the decoder is to go. */
    fun look(nowMs: Long): Boolean {
        if (shown || resting) return false
        val since = unseenSince ?: nowMs.also { unseenSince = it }
        if (nowMs - since < restAfterMs) return false
        resting = true
        return true
    }
}

/**
 * Media3's video renderer, without a decoder while nobody sees the picture ([UnseenPicture]). Media3's own goes on
 * decoding every frame into a surface of its own then (screen off, lurking), and wakes up every 10 ms for it.
 * Without a decoder the renderer still follows the stream, skipping to the newest keyframe, so the player counts as
 * playing all the same and the picture is back within a moment of getting a surface. The stream's data loads as before.
 */
@UnstableApi
class RestingVideoRenderer(builder: Builder, private val unseen: UnseenPicture) : MediaCodecVideoRenderer(builder) {
    override fun handleMessage(messageType: Int, message: Any?) {
        // Before Media3 looks for a surface to decode to.
        if (messageType == Renderer.MSG_SET_VIDEO_OUTPUT) unseen.onOutput(message is Surface)
        super.handleMessage(messageType, message)
    }

    override fun render(positionUs: Long, elapsedRealtimeUs: Long) {
        // Paused, it keeps the decoder: the frame to show again on return may be gone from the buffer.
        if (state == Renderer.STATE_STARTED && unseen.look(clock.elapsedRealtime())) releaseCodec()
        super.render(positionUs, elapsedRealtimeUs)
    }

    override fun shouldInitCodec(codecInfo: MediaCodecInfo): Boolean = !unseen.resting && super.shouldInitCodec(codecInfo)

    override fun getDurationToProgressUs(positionUs: Long, elapsedRealtimeUs: Long, isOnBufferAvailableListenerRegistered: Boolean): Long =
        if (unseen.resting && codec == null && state == Renderer.STATE_STARTED) {
            RESTING_LOOK_US
        } else {
            super.getDurationToProgressUs(positionUs, elapsedRealtimeUs, isOnBufferAvailableListenerRegistered)
        }

    private companion object {
        /** How often a resting renderer looks at the stream (Media3 looks earlier for the sound, or when a surface comes). */
        const val RESTING_LOOK_US = 500_000L
    }
}

/**
 * ExoPlayer's renderers, the video one resting while nobody has seen the picture for [restAfterMs], and none for the
 * stream's own notes (ID3 tags): nothing here reads those, and that renderer alone woke the player every 10 ms.
 */
@UnstableApi
open class RestingRenderersFactory(context: Context, private val restAfterMs: Long = REST_AFTER_MS) : DefaultRenderersFactory(context) {
    override fun buildVideoRenderers(
        context: Context,
        extensionRendererMode: Int,
        mediaCodecSelector: MediaCodecSelector,
        enableDecoderFallback: Boolean,
        eventHandler: Handler,
        eventListener: VideoRendererEventListener,
        allowedVideoJoiningTimeMs: Long,
        out: ArrayList<Renderer>,
    ) {
        out += RestingVideoRenderer(
            MediaCodecVideoRenderer.Builder(context)
                .setCodecAdapterFactory(codecAdapterFactory)
                .setMediaCodecSelector(mediaCodecSelector)
                .setAllowedJoiningTimeMs(allowedVideoJoiningTimeMs)
                .setEnableDecoderFallback(enableDecoderFallback)
                .setEventHandler(eventHandler)
                .setEventListener(eventListener)
                .setMaxDroppedFramesToNotify(MAX_DROPPED_VIDEO_FRAME_COUNT_TO_NOTIFY),
            UnseenPicture(restAfterMs),
        )
    }

    override fun buildMetadataRenderers(context: Context, output: MetadataOutput, outputLooper: Looper, extensionRendererMode: Int, out: ArrayList<Renderer>) = Unit

    companion object {
        /** Longer than any change of screens. */
        const val REST_AFTER_MS = 15_000L
    }
}

/**
 * Leaves the sound out where there is a video, for a player nobody hears: muted, it was decoded and played all the same,
 * which keeps the phone's (or a headset's) audio output awake. A stream that is only sound keeps it, or nothing would play.
 */
@UnstableApi
class SilentTrackSelector(context: Context) : DefaultTrackSelector(context) {
    override fun selectAllTracks(
        definitions: Array<ExoTrackSelection.Definition?>,
        mappedTrackInfo: MappingTrackSelector.MappedTrackInfo,
        rendererFormatSupports: Array<out Array<IntArray>>,
        rendererMixedMimeTypeAdaptationSupports: IntArray,
        params: Parameters,
    ) {
        super.selectAllTracks(definitions, mappedTrackInfo, rendererFormatSupports, rendererMixedMimeTypeAdaptationSupports, params)
        fun renderers(type: Int) = definitions.indices.filter { mappedTrackInfo.getRendererType(it) == type }
        if (renderers(C.TRACK_TYPE_VIDEO).any { definitions[it] != null }) renderers(C.TRACK_TYPE_AUDIO).forEach { definitions[it] = null }
    }
}
