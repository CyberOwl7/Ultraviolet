package app.ultraviolet.ui.channel

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.statusBars
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import app.ultraviolet.ui.common.Motion
import app.ultraviolet.ui.player.LocalMiniDock
import app.ultraviolet.ui.player.LocalPlayer
import app.ultraviolet.ui.player.MiniDock
import app.ultraviolet.ui.player.VideoStill
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Pulling the video down shrinks the channel screen into the mini player's own spot (see [MiniDock]): the video
 * becomes the mini window's video and the screen around it is cut away, so the hand-over to the mini player is
 * seamless. Letting go far enough (or with a flick) leaves the channel with the stream still playing.
 * The shrinking window follows the finger (the spot grabbed stays under it), and the mini window lands where it was
 * let go: the dock moves there.
 */
@Stable
class MinimizeState internal constructor(
    private val scope: CoroutineScope,
    internal val dock: MiniDock,
    startCollapsed: Boolean,
) {
    /** 0 = in place, 1 = exactly where the mini window is. */
    var progress by mutableFloatStateOf(if (startCollapsed) 1f else 0f)
        private set
    private var moving: Job? = null

    /** Down to 0 once the mini window has taken over; the screen itself goes a little later (NavMotion). */
    internal var alpha by mutableFloatStateOf(1f)
        private set

    /** Takes the video's picture for the mini window ([MiniDock.still]). */
    internal var takeStill: suspend () -> Unit = {}
    internal var width = 1f
    internal var height = 1f
    internal var density: Density = Density(1f)
    internal var navLeft = 0f
    internal var navRight = 0f
    internal var navBottom = 0f
    internal var statusTop = 0f

    /** The channel screen this is put on (before its shrink), to place the finger on it. */
    internal var screen: LayoutCoordinates? = null

    /** The window as last drawn, on the screen: top-left corner and width. */
    internal var windowLeft = 0f
    internal var windowTop = 0f
    internal var windowWidth = 1f

    /** The spot grabbed, in window widths from the window's top-left corner; null when no finger holds it. */
    internal var anchor by mutableStateOf<Offset?>(null)
        private set

    /** The finger, on the screen. */
    internal var finger by mutableStateOf(Offset.Zero)
        private set

    /** How far the finger had pulled the window off its way into the dock when let go; fades out with [back]. */
    internal var pull: Offset? = null
        private set

    /** 1 at the moment it was let go, down to 0 once it is in place. */
    internal var back by mutableFloatStateOf(0f)
        private set

    /** [at]: the finger on the screen (null if it can't be placed: then it only shrinks, in place). */
    internal fun dragBy(dy: Float, at: Offset?) {
        if (leaving) return
        moving?.cancel()
        var pull = dy
        if (at != null) {
            if (anchor == null) {
                anchor = Offset((at.x - windowLeft) / windowWidth, (at.y - windowTop) / windowWidth)
            } else {
                // The screen's own distance: the finger's moves on the shrinking video are scaled down.
                pull = at.y - finger.y
            }
            finger = at
        }
        progress = (progress + pull / (height * DRAG_SPAN)).coerceIn(0f, 1f)
    }

    internal fun release(velocityY: Float, onMinimize: () -> Unit) {
        if (leaving) return
        val velocity = velocityY / (height * DRAG_SPAN)
        val commit = progress > COMMIT_FRACTION || (velocityY > FLING_PX_PER_S && progress > 0.03f)
        pull = anchor?.let { a ->
            if (commit) {
                // The mini window goes where the finger has the window when it reaches its size.
                val end = width * endScale(target(), width)
                dock.moveTo(finger.x - a.x * end, finger.y - a.y * end, width, height, density, navLeft, navRight, navBottom)
            }
            anchor = null
            val t = target()
            val base = baseTranslation(progress, t, endScale(t, width), statusTop)
            Offset(windowLeft - base.x, windowTop - statusTop * windowWidth / width - base.y)
        }
        back = if (pull != null) 1f else 0f
        if (commit) {
            collapse(onMinimize)
        } else {
            moving?.cancel()
            moving = scope.launch {
                launch { animate(back, 0f, animationSpec = SETTLE) { v, _ -> back = v } }
                animate(progress, 0f, initialVelocity = velocity, animationSpec = SETTLE) { v, _ -> progress = v.coerceIn(0f, 1f) }
            }
        }
    }

    /** The dock's window in this screen. */
    internal fun target(): Rect = dock.bounds(width, height, density, navLeft, navRight, navBottom)

    /**
     * Leaves the channel ([onMinimize]) and shrinks the rest of the way into the mini window while the screen goes
     * (it stays until then, see NavMotion): the screen under it is back for real at once, so it shows behind the
     * shrinking video instead of a picture of it, or an empty page. That screen is built in the first frames of the
     * shrink, hence [Motion.glide]: on the plain clock those late frames skipped most of the way. The mini window
     * waits until the shrink is really over ([MiniDock.handoffReady]), however long it took.
     */
    fun collapse(onMinimize: () -> Unit) {
        if (leaving) return
        leaving = true
        anchor = null // back pressed with a finger still on it
        val ms = (COLLAPSE_MS * (1f - progress)).toInt().coerceAtLeast(MIN_COLLAPSE_MS)
        dock.handoffDelayMs = ms
        dock.handoffReady = false
        dock.handoff = true
        onMinimize()
        val from = progress
        val fromBack = back
        moving?.cancel()
        moving = scope.launch {
            try {
                Motion.glide(ms) { t ->
                    progress = lerp(from, 1f, t)
                    back = fromBack * (1f - t)
                }
                takeStill()
            } finally {
                dock.handoffReady = true
            }
            // The mini window fades in on top meanwhile, starting a frame or two from now.
            delay(Motion.SHORT / 2L)
            Motion.glide(Motion.SHORT, LinearEasing) { t -> alpha = 1f - t }
        }
    }

    /** It is on its way into the mini window (the channel screen is leaving). */
    var leaving by mutableStateOf(false)
        private set

    /** Grows from the mini window's spot to the full screen (after the mini window was tapped). */
    internal fun expand() {
        val from = progress
        moving?.cancel()
        moving = scope.launch { Motion.glide(EXPAND_MS) { t -> progress = lerp(from, 0f, t) } }
    }

    private companion object {
        const val COMMIT_FRACTION = 0.3f
        /** The whole shrink, from full screen into the mini window. */
        const val COLLAPSE_MS = 360
        const val MIN_COLLAPSE_MS = 160
        const val EXPAND_MS = 360
        const val FLING_PX_PER_S = 1_500f
        /** A drag over this share of the screen's height takes it all the way. */
        const val DRAG_SPAN = 0.6f
        val SETTLE = spring<Float>(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = 420f)
    }
}

@Composable
fun rememberMinimizeState(): MinimizeState {
    val scope = rememberCoroutineScope()
    val dock = LocalMiniDock.current
    val startCollapsed = remember { dock.expanding }
    val state = remember { MinimizeState(scope, dock, startCollapsed) }
    LaunchedEffect(Unit) {
        if (startCollapsed) {
            dock.expanding = false
            state.expand()
        }
    }
    val player = LocalPlayer.current
    val view = LocalView.current
    val density = LocalDensity.current
    val dir = LocalLayoutDirection.current
    val nav = WindowInsets.navigationBars
    val status = WindowInsets.statusBars
    val navLeft = nav.getLeft(density, dir).toFloat()
    val navRight = nav.getRight(density, dir).toFloat()
    val navBottom = nav.getBottom(density).toFloat()
    val statusTop = status.getTop(density).toFloat()
    SideEffect {
        // The pill has no video to hand over to.
        state.takeStill = { dock.still = if (dock.compact) null else VideoStill.of(player, view) }
        state.density = density
        state.navLeft = if (dir == LayoutDirection.Ltr) navLeft else navRight
        state.navRight = if (dir == LayoutDirection.Ltr) navRight else navLeft
        state.navBottom = navBottom
        state.statusTop = statusTop
    }
    return state
}

/**
 * The screen's shrink into the mini window: put it on the whole channel screen (full-screen, edge to edge).
 * The screen is scaled to the window's width and moved so its video (just under the status bar) lands on the
 * window's video; everything below the window's height is cut away, with the window's rounded corners. While a
 * finger holds it, it is moved so the spot grabbed stays under the finger; once let go, it glides from there into
 * the window's spot (or back).
 */
fun Modifier.minimizeTransform(state: MinimizeState): Modifier =
    onSizeChanged {
        state.width = it.width.toFloat().coerceAtLeast(1f)
        state.height = it.height.toFloat().coerceAtLeast(1f)
    }.onPlaced { state.screen = it }.graphicsLayer {
        val p = state.progress
        val anchor = state.anchor
        val back = state.back
        if (p <= 0f && anchor == null && back <= 0f) {
            state.windowLeft = 0f
            state.windowTop = state.statusTop
            state.windowWidth = size.width
            return@graphicsLayer
        }
        val target = state.target()
        val endScale = endScale(target, size.width)
        val scale = lerp(1f, endScale, p)
        var t = baseTranslation(p, target, endScale, state.statusTop)
        if (anchor != null) {
            val w = size.width * scale
            t = Offset(state.finger.x - anchor.x * w, state.finger.y - anchor.y * w - state.statusTop * scale)
        } else if (back > 0f) {
            state.pull?.let { t += it * back }
        }
        val (tx, ty) = t
        state.windowLeft = tx
        state.windowTop = ty + state.statusTop * scale
        state.windowWidth = (size.width * scale).coerceAtLeast(1f)
        // In landscape the bars are hidden and the video starts at the top.
        val topCut = lerp(0f, state.statusTop, p)
        val bottom = lerp(size.height, state.statusTop + target.height / endScale, p)
        val corner = lerp(0f, MiniDock.CORNER.toPx() / endScale, p)
        transformOrigin = TransformOrigin(0f, 0f)
        scaleX = scale
        scaleY = scale
        translationX = tx
        translationY = ty
        alpha = state.alpha
        shape = WindowShape(topCut, bottom, corner)
        clip = true
        shadowElevation = (14 * p).dp.toPx()
    }

/** The screen's scale once it is the dock's [target] window. */
private fun endScale(target: Rect, width: Float) = (target.width / width).coerceIn(0.05f, 1f)

/** The screen's move on its way into the dock's [target] at [p], without the finger (its video under the status bar). */
private fun baseTranslation(p: Float, target: Rect, endScale: Float, statusTop: Float) =
    Offset(lerp(0f, target.left, p), lerp(0f, target.top - statusTop * endScale, p))

/**
 * The part of the screen still shown: a rounded rectangle from [top] to [bottom], full width. A rounded outline, not a
 * path: the system clips those itself, while a path is cut out anew on every frame.
 */
private class WindowShape(private val top: Float, private val bottom: Float, private val corner: Float) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
        val r = androidx.compose.ui.geometry.CornerRadius(corner, corner)
        return Outline.Rounded(RoundRect(0f, top, size.width, bottom.coerceAtMost(size.height), r))
    }
}
