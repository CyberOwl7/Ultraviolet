package app.ultraviolet.ui.player

import android.graphics.Rect
import androidx.annotation.OptIn
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect as ComposeRect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.unit.IntSize
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.compose.ContentFrame
import app.ultraviolet.settings.ResizeMode
import app.ultraviolet.ui.common.PipController
import app.ultraviolet.ui.newyear.videoPicture
import kotlin.math.roundToInt

/**
 * The video, always in its own aspect ratio unless asked otherwise ([resizeMode]: Fit = black bars, Fill = zoomed
 * to fill, Stretch), with pinch-to-zoom and pan when [zoomable] (fullscreen). One SurfaceView for the player's
 * whole life on a screen: keep this composable in place (e.g. movableContentOf) across PiP and rotation, so the
 * surface isn't recreated (that's the black flash). The last frame stays up while the stream reloads or switches
 * to its ad-free backup copy (`keepContentOnReset`), instead of going black.
 *
 * [pip]: told where the picture really is (not the black bars), so the PiP window grows out of the video.
 */
@OptIn(UnstableApi::class)
@Composable
fun VideoSurface(
    player: Player,
    modifier: Modifier = Modifier,
    resizeMode: ResizeMode = ResizeMode.Fit,
    zoomable: Boolean = false,
    pip: PipController? = null,
) {
    val zoom = remember { ZoomState() }
    LaunchedEffect(zoomable) { if (!zoomable) zoom.reset() }
    var videoSize by remember { mutableStateOf(player.videoSize) }
    DisposableEffect(player) {
        videoSize = player.videoSize
        val listener = object : Player.Listener {
            override fun onVideoSizeChanged(size: VideoSize) {
                videoSize = size
            }
        }
        player.addListener(listener)
        onDispose { player.removeListener(listener) }
    }
    // Where the frame is in the window; with the video's size, that tells PiP where the picture is.
    var frame by remember { mutableStateOf<VideoGeometry.Bounds?>(null) }
    val fitted = resizeMode == ResizeMode.Fit && zoom.scale == 1f
    LaunchedEffect(pip, frame, videoSize, fitted) {
        val b = frame ?: return@LaunchedEffect
        val shown = if (fitted) VideoGeometry.fit(b, videoSize) else b
        val rect = Rect(shown.left.roundToInt(), shown.top.roundToInt(), shown.right.roundToInt(), shown.bottom.roundToInt())
        pip?.setSourceRect(rect.takeUnless { it.isEmpty })
    }
    val scaling = when (resizeMode) {
        ResizeMode.Fit -> ContentScale.Fit
        ResizeMode.Fill -> ContentScale.Crop
        ResizeMode.Stretch -> ContentScale.FillBounds
    }
    // Handed over from the mini window or the channel screen: its last picture, until this surface has one.
    val dock = LocalMiniDock.current
    var still by remember {
        val handed = dock.still?.takeIf { it.fits(player.currentMediaItem?.mediaId) }
        dock.still = null
        mutableStateOf(handed)
    }
    Box(
        modifier
            .clipToBounds()
            .videoPicture { f ->
                if (!fitted) return@videoPicture f
                val p = VideoGeometry.fit(VideoGeometry.Bounds(f.left, f.top, f.right, f.bottom), videoSize)
                ComposeRect(p.left, p.top, p.right, p.bottom)
            }
            .then(if (zoomable) Modifier.pinchToZoom(zoom) else Modifier)
            .then(
                if (pip == null) {
                    Modifier
                } else {
                    Modifier.onGloballyPositioned { coords ->
                        val b = coords.boundsInWindow()
                        frame = VideoGeometry.Bounds(b.left, b.top, b.right, b.bottom)
                    }
                },
            ),
    ) {
        ContentFrame(
            player = player,
            modifier = Modifier.fillMaxSize().graphicsLayer {
                scaleX = zoom.scale
                scaleY = zoom.scale
                translationX = zoom.offset.x
                translationY = zoom.offset.y
            },
            contentScale = scaling,
            keepContentOnReset = true,
            shutter = {
                Box(Modifier.fillMaxSize().background(Color.Black)) {
                    still?.let { Image(it.image, null, Modifier.fillMaxSize(), contentScale = scaling) }
                }
                // Uncovered: it has done its job, and a later cover is plain black again.
                DisposableEffect(Unit) { onDispose { still = null } }
            },
        )
    }
}

/** Pinch zoom (1-4x) and pan of the video; the pan is kept inside the picture. */
@Stable
class ZoomState {
    var scale by mutableFloatStateOf(1f)
        private set
    var offset by mutableStateOf(Offset.Zero)
        private set

    fun reset() {
        scale = 1f
        offset = Offset.Zero
    }

    internal fun transform(zoomChange: Float, pan: Offset, size: IntSize) {
        val next = (scale * zoomChange).coerceIn(1f, MAX_ZOOM)
        // How far the zoomed picture reaches past the frame on each side: the pan can't show what's beyond.
        val maxX = size.width * (next - 1f) / 2f
        val maxY = size.height * (next - 1f) / 2f
        val moved = offset * (next / scale) + pan
        scale = next
        offset = Offset(moved.x.coerceIn(-maxX, maxX), moved.y.coerceIn(-maxY, maxY))
    }

    private companion object {
        const val MAX_ZOOM = 4f
    }
}

/**
 * Two fingers zoom; one finger pans while zoomed in. Only what it uses is consumed, so a tap still reaches the
 * gesture layer and a one-finger drag at 1x still reaches swipe-down-to-minimize.
 */
private fun Modifier.pinchToZoom(state: ZoomState): Modifier = pointerInput(state) {
    awaitEachGesture {
        awaitFirstDown(requireUnconsumed = false)
        do {
            val event = awaitPointerEvent()
            val pressed = event.changes.count { it.pressed }
            if (pressed >= 2 || state.scale > 1f) {
                val zoomChange = event.calculateZoom()
                val pan = event.calculatePan()
                if (zoomChange != 1f || pan != Offset.Zero) {
                    state.transform(zoomChange, pan, size)
                    event.changes.forEach { if (it.positionChanged()) it.consume() }
                }
            }
        } while (event.changes.any { it.pressed })
    }
}

/** Where a video of a given size is drawn inside a frame when fitted (letterboxed). Pure, for PiP's source rect. */
object VideoGeometry {
    data class Bounds(val left: Float, val top: Float, val right: Float, val bottom: Float)

    fun fit(frame: Bounds, video: VideoSize): Bounds = fit(
        frame.left, frame.top, frame.right - frame.left, frame.bottom - frame.top,
        video.width * video.pixelWidthHeightRatio, video.height.toFloat(),
    )

    /** The fitted picture of [videoWidth]x[videoHeight] in the frame at ([left], [top]) of [width]x[height]. */
    fun fit(left: Float, top: Float, width: Float, height: Float, videoWidth: Float, videoHeight: Float): Bounds {
        if (videoWidth <= 0f || videoHeight <= 0f || width <= 0f || height <= 0f) return Bounds(left, top, left + width, top + height)
        val videoAspect = videoWidth / videoHeight
        val frameAspect = width / height
        return if (videoAspect > frameAspect) {
            val h = width / videoAspect
            val y = top + (height - h) / 2f
            Bounds(left, y, left + width, y + h)
        } else {
            val w = height * videoAspect
            val x = left + (width - w) / 2f
            Bounds(x, top, x + w, top + height)
        }
    }
}
