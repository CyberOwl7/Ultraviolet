package app.ultraviolet.playback

import android.view.Surface
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.TextureView
import androidx.media3.common.ForwardingSimpleBasePlayer
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import com.google.common.util.concurrent.ListenableFuture

/**
 * The one player the media session (and through it every screen, the notification, PiP and the mini player) sees,
 * while the ExoPlayer behind it can be exchanged: a seamless switch between two copies of a stream loads the other
 * copy in a second ExoPlayer and then makes that one [current] (see StreamSwitcher).
 *
 * Media3's ForwardingSimpleBasePlayer does the forwarding and, on a swap, compares the two players' states and
 * reports the differences to the session's controllers (timeline, position, tracks, video size…) like any other
 * change. What it doesn't do is move the video output: that is remembered here and handed over first, the old
 * player letting go of the surface before the new one takes it (a surface takes one producer at a time; ExoPlayer
 * blocks until its renderer has let go). The surface itself stays, so the last frame stays up until the new
 * player's first one replaces it.
 */
@UnstableApi
class SwappablePlayer(initial: ExoPlayer) : ForwardingSimpleBasePlayer(initial) {
    /** The ExoPlayer that plays now. */
    val current: ExoPlayer get() = player as ExoPlayer

    /** The surface (or view) the screen gave the player, if any; moved along on a swap. */
    private var output: Any? = null

    /** Something shows the picture now. */
    val pictureShown: Boolean get() = output != null

    /**
     * Rewrites what the media session's controllers (the notification, the lock screen) see of the playing item's
     * metadata (NotificationPicture), given the item; null shows it as it is. Main thread.
     */
    var metadataOverride: ((MediaMetadata, MediaItem?) -> MediaMetadata)? = null
        set(value) {
            field = value
            invalidateState()
        }

    override fun getState(): State {
        val state = super.getState()
        val rewrite = metadataOverride ?: return state
        if (state.timeline.isEmpty) return state
        val metadata = rewrite(state.currentMetadata, current.currentMediaItem)
        if (metadata == state.currentMetadata) return state
        return state.buildUpon().setPlaylist(state.timeline, state.currentTracks, metadata).build()
    }

    override fun handleSetVideoOutput(videoOutput: Any): ListenableFuture<*> {
        output = videoOutput
        return super.handleSetVideoOutput(videoOutput)
    }

    override fun handleClearVideoOutput(videoOutput: Any?): ListenableFuture<*> {
        if (videoOutput == null || videoOutput == output) output = null
        return super.handleClearVideoOutput(videoOutput)
    }

    /** Step 1 of a swap: the video output goes from [current] to [next] (no-op without one). */
    fun moveVideoOutputTo(next: ExoPlayer) {
        val old = current
        when (val o = output ?: return) {
            is SurfaceView -> {
                old.clearVideoSurfaceView(o)
                next.setVideoSurfaceView(o)
            }
            is TextureView -> {
                old.clearVideoTextureView(o)
                next.setVideoTextureView(o)
            }
            is SurfaceHolder -> {
                old.clearVideoSurfaceHolder(o)
                next.setVideoSurfaceHolder(o)
            }
            is Surface -> {
                old.clearVideoSurface(o)
                next.setVideoSurface(o)
            }
        }
    }

    /** Step 2: [next] is the player from now on (its events, its state); the old one is still to be released. */
    fun forwardTo(next: ExoPlayer) = setPlayer(next)
}
