package app.ultraviolet.ui.player

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Where the mini player sits, shared by the mini player and the channel screen, so pulling a channel down shrinks
 * it straight into the mini window's spot (and tapping the mini window grows the channel back out of it) instead of
 * sliding off the bottom first and the mini window popping up somewhere else afterwards.
 */
@Stable
class MiniDock(fx: Float = 1f, fy: Float = 1f) {
    /** The window's place as a fraction of the free room (kept across rotation: same corner). */
    var fx by mutableFloatStateOf(fx)
    var fy by mutableFloatStateOf(fy)

    /** Room kept free under it (the start screen's floating tab bar). Set by AppNav for the screen below. */
    var bottomExtra: Dp = 0.dp

    /** The small pill (lurking, audio only) instead of the video window. */
    var compact: Boolean = false

    /** The channel screen is shrinking into the window itself: no exit slide, the window takes over once it's there. */
    var handoff by mutableStateOf(false)

    /** How long the shrink under way should take (ms): the channel screen is kept for longer than that (NavMotion). */
    var handoffDelayMs: Int = 0

    /**
     * The shrink is over: the window takes the video now (before, the shrinking channel screen still shows it; the
     * video goes to one surface at a time).
     */
    var handoffReady by mutableStateOf(false)

    /** The video's last picture on the surface it is leaving, for the one it goes to ([VideoStill]). */
    internal var still: VideoStill? = null

    /** The window was tapped: the channel screen starts at the window's place and grows from there. */
    var expanding by mutableStateOf(false)

    /** The window's bounds in a full-screen box of [width] x [height] px, with the navigation bars' insets. */
    fun bounds(width: Float, height: Float, density: Density, navLeft: Float, navRight: Float, navBottom: Float): Rect {
        val room = room(width, height, density, navLeft, navRight, navBottom)
        val left = room.left + fx * room.freeX
        val top = room.top + fy * room.freeY
        return Rect(left, top, left + room.w, top + room.h)
    }

    /** Puts the window's top-left corner as near [left], [top] as it fits (where the channel screen was let go). */
    fun moveTo(left: Float, top: Float, width: Float, height: Float, density: Density, navLeft: Float, navRight: Float, navBottom: Float) {
        val room = room(width, height, density, navLeft, navRight, navBottom)
        if (room.freeX > 0f) fx = ((left - room.left) / room.freeX).coerceIn(0f, 1f)
        if (room.freeY > 0f) fy = ((top - room.top) / room.freeY).coerceIn(0f, 1f)
    }

    /**
     * How far (px, to the right; negative: to the left) the window has to go to be off a [width] px wide screen, over
     * the edge it is nearer to: where it goes when closed.
     */
    fun wayOut(width: Int, density: Density): Int = with(density) {
        val pad = PAD.toPx()
        val w = (if (compact) COMPACT_WIDTH else WIDTH).toPx()
        val left = pad + fx * (width - w - pad * 2).coerceAtLeast(0f)
        val clear = OUT_CLEAR.toPx()
        (if (fx >= 0.5f) width - left + clear else -(left + w + clear)).roundToInt()
    }

    /** How far (px) the window is dragged out over the left (negative) or right edge; it closes when let go far enough out. */
    var over by mutableFloatStateOf(0f)

    /** Moves the window sideways by [dx] px in [free] px of room; what goes past an edge pushes it out over that edge. */
    fun dragX(dx: Float, free: Float) {
        val at = fx * free + over + dx
        val inside = at.coerceIn(0f, free)
        over = at - inside
        // Without room (a narrow window) its side still says which way it leaves.
        if (free > 0f) fx = inside / free else if (over != 0f) fx = if (over > 0f) 1f else 0f
    }

    private class Room(val left: Float, val top: Float, val w: Float, val h: Float, val freeX: Float, val freeY: Float)

    private fun room(width: Float, height: Float, density: Density, navLeft: Float, navRight: Float, navBottom: Float): Room =
        with(density) {
            val pad = PAD.toPx()
            val w = (if (compact) COMPACT_WIDTH else WIDTH).toPx()
            val h = if (compact) COMPACT_HEIGHT.toPx() else w * 9f / 16f + BAR.toPx()
            val left = navLeft + pad
            val top = pad
            val freeX = (width - navRight - pad - left - w).coerceAtLeast(0f)
            val freeY = (height - navBottom - pad - bottomExtra.toPx() - top - h).coerceAtLeast(0f)
            Room(left, top, w, h, freeX, freeY)
        }

    companion object {
        /**
         * Whether the window, [width] px wide and let go [over] px past an edge, closes: pushed far enough out, or flung
         * out ([velocity], at least [fling]) from the edge it was already at ([fromEdge]). Not flung across the screen:
         * that is moving it to the other side. A fling back in keeps it.
         */
        fun closes(over: Float, velocity: Float, width: Float, fling: Float, fromEdge: Boolean): Boolean = when {
            over == 0f -> false
            abs(velocity) >= fling && velocity * over < 0f -> false
            fromEdge && abs(velocity) >= fling -> true
            else -> abs(over) >= width * OUT_FRACTION
        }

        /** This much of the window past the edge: it closes when let go. */
        const val OUT_FRACTION = 0.35f
        val PAD = 12.dp
        val WIDTH = 208.dp
        val COMPACT_WIDTH = 240.dp
        val COMPACT_HEIGHT = 56.dp
        /** The name and buttons under the video. */
        val BAR = 40.dp
        val CORNER = 18.dp
        /** Past the edge: its shadow, and navigation bars at a side, which move the window in ([wayOut] ignores them). */
        private val OUT_CLEAR = 64.dp
        val Saver = listSaver<MiniDock, Float>({ listOf(it.fx, it.fy) }, { MiniDock(it[0], it[1]) })
    }
}

val LocalMiniDock = staticCompositionLocalOf { MiniDock() }
