package app.ultraviolet.ui.player

import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.PixelCopy
import android.view.SurfaceView
import android.view.View
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.view.descendants
import androidx.media3.common.Player
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

/**
 * The picture as it was when the video went from the channel screen to the mini window or back. Each has a surface of
 * its own, black until the player has drawn on it: the new one shows this meanwhile ([VideoSurface]).
 */
class VideoStill internal constructor(private val mediaId: String, val image: ImageBitmap, private val takenAt: Long) {
    /** Only for the stream it was taken of, and only right after. */
    internal fun fits(mediaId: String?): Boolean = mediaId == this.mediaId && SystemClock.uptimeMillis() - takenAt < FRESH_MS

    companion object {
        private const val FRESH_MS = 2_000L
        /** Longer than a copy normally takes (a frame or so); past it the hand-over goes on without a still. */
        private const val COPY_MS = 60L
        private const val MAX_WIDTH = 960

        /**
         * A copy of the video on screen in [view]'s window; null when there isn't exactly one video, or the copy
         * fails or takes too long. The player isn't touched.
         */
        internal suspend fun of(player: Player?, view: View): VideoStill? {
            val mediaId = player?.currentMediaItem?.mediaId ?: return null
            val root = view.rootView as? android.view.ViewGroup ?: return null
            val video = root.descendants.filterIsInstance<SurfaceView>()
                .filter { it.isShown && it.width > 0 && it.height > 0 && it.holder.surface.isValid }
                .singleOrNull() ?: return null
            val width = video.width.coerceAtMost(MAX_WIDTH)
            val height = (video.height.toLong() * width / video.width).toInt().coerceAtLeast(1)
            val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            val copied = withTimeoutOrNull(COPY_MS) {
                suspendCancellableCoroutine { done ->
                    try {
                        PixelCopy.request(
                            video, bitmap,
                            { result -> if (done.isActive) done.resume(result == PixelCopy.SUCCESS) },
                            Handler(Looper.getMainLooper()),
                        )
                    } catch (_: IllegalArgumentException) { // the surface went just now
                        done.resume(false)
                    }
                }
            }
            return if (copied == true) VideoStill(mediaId, bitmap.asImageBitmap(), SystemClock.uptimeMillis()) else null
        }
    }
}
