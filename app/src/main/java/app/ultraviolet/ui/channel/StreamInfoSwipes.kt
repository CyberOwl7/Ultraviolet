package app.ultraviolet.ui.channel

import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.ultraviolet.settings.FoldPart
import app.ultraviolet.settings.PanelFolds
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.sign

/**
 * The rules of the stream-info swipes, kept pure for tests.
 *
 * - In two steps ([foldTwoSteps]): what the swipe is on (the stream info, or the event bars over the chat) goes first; the
 *   same swipe carried on takes the other as well, and the other way round for getting them back.
 * - On the info block (portrait): up hides it, down shows it; it follows the finger and settles at the nearer end,
 *   or in the direction of a flick faster than [FLING_DP_PER_S].
 * - On the player (portrait and landscape): up hides the info; down pulls the screen into the mini player
 *   (SwipeToMinimize), whether the info is shown or hidden. Hidden info comes back from its peek under the player
 *   (tap or swipe down on it). Down shows the info only where the screen can't be minimised (no video yet).
 *   Earlier, down showed hidden info first, so minimising took two swipes; the user found that a trap.
 * - A swipe is only taken once the finger moved more than the touch slop, and more vertically than horizontally;
 *   a second finger (pinch-zoom) ends it, and anything another gesture already consumed (zoomed-in pan, the volume
 *   slider) is never taken. Taps, double taps and long presses stay with the player's gesture layer.
 */
object InfoSwipe {
    /** A flick at least this fast decides the direction, whatever the position. */
    const val FLING_DP_PER_S = 400f

    enum class Target { Info, Minimize, None }

    /** Where the info should settle after a drag: shown (true) or hidden. [velocityY] > 0 is downwards. */
    fun settle(fraction: Float, velocityY: Float, flingThreshold: Float): Boolean = when {
        velocityY >= flingThreshold -> true
        velocityY <= -flingThreshold -> false
        else -> fraction >= 0.5f
    }

    /**
     * What a vertical swipe on the player moves, from its first direction ([dy] < 0 = up). [infoFraction]: how far
     * the info (or the event bars, whichever has further to go) is shown (0..1), null where there is nothing to move.
     */
    fun target(dy: Float, infoFraction: Float?, canMinimize: Boolean): Target = when {
        dy < 0f -> if (infoFraction != null && infoFraction > 0f) Target.Info else Target.None
        canMinimize -> Target.Minimize
        infoFraction != null && infoFraction < 1f -> Target.Info
        else -> Target.None
    }

    /**
     * Whether the movement since the press ([dx], [dy]) is a vertical swipe: true once past [slop] and more vertical
     * than horizontal, false once it is clearly horizontal (not ours), null while undecided.
     */
    fun vertical(dx: Float, dy: Float, slop: Float): Boolean? = when {
        abs(dy) > slop && abs(dy) > abs(dx) -> true
        abs(dx) > slop -> false
        else -> null
    }
}

/** Where the finger has moved the two parts of a [FoldDrag] to. [moved]: its way, kept within what there is to move. */
internal data class FoldedTo(val near: Float, val far: Float, val moved: Float)

/**
 * The two steps of a fold swipe: the finger moves the part at hand first, and once that is all folded (or shown) and it
 * goes on, past a little [notch] that makes the first step easy to stop at, the other one. Back the same way.
 * [nearFrom], [farFrom]: how far each was shown when the finger came down; the ranges are their heights (0: not there).
 */
internal fun foldTwoSteps(moved: Float, nearFrom: Float, nearRange: Float, farFrom: Float, farRange: Float, notch: Float): FoldedTo {
    val way = sign(moved)
    fun left(from: Float, range: Float) = (if (moved < 0) from else 1f - from) * range
    val first = left(nearFrom, nearRange)
    val second = left(farFrom, farRange)
    val gap = if (first > 0f && second > 0f) notch else 0f
    val far = (abs(moved) - first - gap).coerceIn(0f, second)
    val near = abs(moved).coerceAtMost(first)
    return FoldedTo(
        near = if (nearRange > 0f) (nearFrom + way * near / nearRange).coerceIn(0f, 1f) else nearFrom,
        far = if (farRange > 0f) (farFrom + way * far / farRange).coerceIn(0f, 1f) else farFrom,
        moved = way * abs(moved).coerceAtMost(first + gap + second),
    )
}

/** How far one part (the stream info, the event bars) is shown (0 = folded, 1 = shown), following the finger, then settling with a spring. */
@Stable
class FoldState internal constructor(
    private val scope: CoroutineScope,
    shown: Boolean,
    private val onSettle: (Boolean) -> Unit,
) {
    var fraction by mutableFloatStateOf(if (shown) 1f else 0f)
        private set

    /** Pixels from folded to fully shown (the layout sets it from the measured height); 0 with nothing to show. */
    var range: Float = 0f
        internal set(value) {
            field = value.coerceAtLeast(0f)
        }

    private var settling: Job? = null
    /** Where it settles, or settled last. */
    private var goal = shown

    internal fun moveTo(to: Float) {
        settling?.cancel()
        fraction = to
    }

    internal fun settle(velocityY: Float, flingThreshold: Float) =
        animateTo(InfoSwipe.settle(fraction, velocityY, flingThreshold), velocityY)

    /** Goes on to where it was settling before it was held halfway. */
    internal fun goOn() {
        if (fraction > 0f && fraction < 1f) animateTo(goal)
    }

    fun animateTo(show: Boolean, velocityY: Float = 0f) {
        goal = show
        onSettle(show)
        settling?.cancel()
        settling = scope.launch {
            // No bounce, about 250 ms; jumps to the end with animations turned off (Compose's duration scale).
            animate(fraction, if (show) 1f else 0f, initialVelocity = velocityY / range.coerceAtLeast(1f), animationSpec = spring(dampingRatio = 1f, stiffness = 500f)) { v, _ ->
                fraction = v
            }
        }
    }
}

/** One finger folding [near], then [far] ([foldTwoSteps]). */
@Stable
class FoldDrag(private val near: FoldState, private val far: FoldState?, private val notch: Float) {
    private var nearFrom = 0f
    private var farFrom = 0f
    private var moved = 0f

    private val parts get() = listOfNotNull(near, far).filter { it.range > 0f }
    /** How far the part shown most, and the one shown least, is; null with nothing to fold. */
    internal val most: Float? get() = parts.maxOfOrNull { it.fraction }
    internal val least: Float? get() = parts.minOfOrNull { it.fraction }

    fun start() {
        // Both held where they are: they may still be settling from the swipe before.
        near.moveTo(near.fraction)
        far?.moveTo(far.fraction)
        nearFrom = near.fraction
        farFrom = far?.fraction ?: 0f
        moved = 0f
    }

    fun dragBy(dy: Float) {
        val to = foldTwoSteps(moved + dy, nearFrom, near.range, farFrom, far?.range ?: 0f, notch)
        moved = to.moved
        near.moveTo(to.near)
        if (far != null && to.far != far.fraction) far.moveTo(to.far)
    }

    /** Let go: each goes to its nearer end, the one the finger was on also by a flick. */
    fun settle(velocityY: Float, flingThreshold: Float) {
        val onFar = far != null && far.range > 0f && far.fraction != farFrom
        if (onFar) far.settle(velocityY, flingThreshold) else far?.goOn()
        near.settle(if (onFar) 0f else velocityY, flingThreshold)
    }
}

/** The fold of [part] in [channel]'s screen. In [focus] it starts folded, and what is done to it then isn't remembered. */
@Composable
fun rememberFoldState(part: FoldPart, channel: String, folds: PanelFolds, focus: Boolean): FoldState {
    val scope = rememberCoroutineScope()
    val stored by folds.stored.collectAsStateWithLifecycle()
    val read = stored != null
    val focused by rememberUpdatedState(focus)
    val state = remember(part, channel, folds, read) {
        FoldState(scope, shown = !focus && folds.isShown(part, channel)) { if (!focused) folds.left(part, channel, it) }
    }
    var was by remember(state) { mutableStateOf(focus) }
    LaunchedEffect(state, focus) {
        if (was == focus) return@LaunchedEffect
        was = focus
        state.animateTo(!focus && folds.isShown(part, channel))
    }
    return state
}

/** What a vertical swipe on the player can move; read when each swipe starts. */
@Stable
class PlayerSwipes internal constructor(
    private val info: () -> FoldDrag?,
    private val minimize: MinimizeState,
    private val canMinimize: () -> Boolean,
    private val onMinimize: () -> Unit,
) {
    internal fun start(dy: Float): InfoSwipe.Target {
        val fold = info()
        return InfoSwipe.target(dy, if (dy < 0f) fold?.most else fold?.least, canMinimize()).also { if (it == InfoSwipe.Target.Info) fold?.start() }
    }

    /** The player, to place the finger on the channel screen. */
    internal var player: LayoutCoordinates? = null

    /** [at]: the finger on the player. */
    internal fun drag(target: InfoSwipe.Target, dy: Float, at: Offset) {
        when (target) {
            InfoSwipe.Target.Info -> info()?.dragBy(dy)
            InfoSwipe.Target.Minimize -> minimize.dragBy(dy, onScreen(at))
            InfoSwipe.Target.None -> Unit
        }
    }

    private fun onScreen(at: Offset): Offset? {
        val screen = minimize.screen?.takeIf { it.isAttached } ?: return null
        val from = player?.takeIf { it.isAttached } ?: return null
        return screen.localPositionOf(from, at)
    }

    internal fun end(target: InfoSwipe.Target, velocityY: Float, flingThreshold: Float) {
        when (target) {
            InfoSwipe.Target.Info -> info()?.settle(velocityY, flingThreshold)
            InfoSwipe.Target.Minimize -> minimize.release(velocityY, onMinimize)
            InfoSwipe.Target.None -> Unit
        }
    }
}

/** [info]: what the player's swipes fold away, the stream info and then the event bars (null: nothing). */
@Composable
fun rememberPlayerSwipes(
    info: FoldDrag?,
    minimize: MinimizeState,
    canMinimize: Boolean,
    onMinimize: () -> Unit,
): PlayerSwipes {
    val latestInfo by rememberUpdatedState(info)
    val latestCanMinimize by rememberUpdatedState(canMinimize)
    val latestOnMinimize by rememberUpdatedState(onMinimize)
    return remember(minimize) { PlayerSwipes({ latestInfo }, minimize, { latestCanMinimize }, { latestOnMinimize() }) }
}

/**
 * Vertical swipes on the video (see [InfoSwipe] for the rules). Put it on the player box, outside its tap and
 * pinch-zoom layers, so those see each touch first.
 *
 * [systemEdge]: a strip at the top of the window where swipes are the system's, not ours. In landscape full screen
 * the status bar is hidden and a pull from the top edge (to bring it and the notifications down) lands on the video
 * too: without this, it minimised the stream as well.
 */
fun Modifier.playerSwipes(swipes: PlayerSwipes, enabled: Boolean, systemEdge: Dp = 0.dp): Modifier =
    if (!enabled) this else onPlaced { swipes.player = it }.pointerInput(swipes, systemEdge) {
    val slop = viewConfiguration.touchSlop
    val fling = InfoSwipe.FLING_DP_PER_S.dp.toPx()
    val edge = systemEdge.toPx()
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false)
        if (edge > 0f) {
            val y = swipes.player?.takeIf { it.isAttached }?.localToWindow(down.position)?.y ?: down.position.y
            if (y < edge) return@awaitEachGesture
        }
        val velocity = VelocityTracker()
        velocity.addPosition(down.uptimeMillis, down.position)
        var moved = Offset.Zero
        var target: InfoSwipe.Target? = null
        while (true) {
            val event = awaitPointerEvent()
            val change = event.changes.firstOrNull { it.id == down.id }
            // A second finger is a pinch; a consumed move belongs to someone else (zoomed pan, slider).
            if (change == null || event.changes.count { it.pressed } > 1 || change.isConsumed) {
                target?.let { swipes.end(it, 0f, fling) }
                return@awaitEachGesture
            }
            if (!change.pressed) {
                target?.let { swipes.end(it, velocity.calculateVelocity().y, fling) }
                return@awaitEachGesture
            }
            velocity.addPosition(change.uptimeMillis, change.position)
            val delta = change.positionChange()
            val current = target
            if (current != null) {
                change.consume()
                swipes.drag(current, delta.y, change.position)
                continue
            }
            moved += delta
            when (InfoSwipe.vertical(moved.x, moved.y, slop)) {
                null -> Unit
                false -> return@awaitEachGesture
                true -> {
                    val chosen = swipes.start(moved.y)
                    if (chosen == InfoSwipe.Target.None) return@awaitEachGesture
                    target = chosen
                    change.consume()
                    // What went past the slop moves it at once, so it doesn't lag behind the finger.
                    swipes.drag(chosen, moved.y - sign(moved.y) * slop, change.position)
                }
            }
        }
    }
}
