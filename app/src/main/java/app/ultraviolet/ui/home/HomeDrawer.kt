package app.ultraviolet.ui.home

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animate
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.findRootCoordinates
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.ultraviolet.R
import app.ultraviolet.ui.channel.InfoSwipe
import app.ultraviolet.ui.common.Motion
import app.ultraviolet.ui.common.ThemedStatusBarIcons
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * The start screen as a menu over a channel, on any window size: it slides in from the left with the finger
 * ([homeDrawerSwipe]) or by the player's menu button, and the channel keeps its whole size under it.
 */
class HomeDrawerState internal constructor(private val scope: CoroutineScope, open: Boolean = false) {
    /** 0 = away, 1 = all the way out. */
    var shown by mutableFloatStateOf(if (open) 1f else 0f)
        private set

    /** Out, or on its way there. */
    var isOpen by mutableStateOf(open)
        private set

    /** There is a channel under it to open over. */
    var available by mutableStateOf(false)
        internal set

    /** The panel's width in pixels, as last laid out. */
    internal var width = 1f
    private var moving: Job? = null

    fun open() {
        if (available) moveTo(true)
    }

    fun close() = moveTo(false)

    /** Gone at once: picture-in-picture shows the video alone. */
    internal fun hide() {
        moving?.cancel()
        isOpen = false
        shown = 0f
    }

    internal fun dragBy(dx: Float) {
        moving?.cancel()
        shown = (shown + dx / width).coerceIn(0f, 1f)
    }

    /** The finger let go at [velocity] (pixels per second); [fling]: from there on its direction decides. */
    internal fun release(velocity: Float, fling: Float) = moveTo(available && settlesOpen(shown, velocity, fling))

    private fun moveTo(open: Boolean) {
        isOpen = open
        val from = shown
        val to = if (open) 1f else 0f
        moving?.cancel()
        if (from == to) return
        moving = scope.launch {
            // Out: its pages are built in the first frames, which the plain clock would skip (Motion.glide).
            if (open) Motion.glide(Motion.MEDIUM, Motion.EmphasizedDecelerate) { t -> shown = from + (to - from) * t }
            else animate(from, to, animationSpec = Motion.move()) { v, _ -> shown = v }
        }
    }

    internal companion object {
        fun settlesOpen(shown: Float, velocity: Float, fling: Float): Boolean = when {
            velocity >= fling -> true
            velocity <= -fling -> false
            else -> shown >= 0.5f
        }

        fun saver(scope: CoroutineScope) = Saver<HomeDrawerState, Boolean>(save = { it.isOpen }, restore = { HomeDrawerState(scope, it) })
    }
}

/** The channel screen's way to the menu; null where there is none (previews, tests). */
val LocalHomeDrawer = staticCompositionLocalOf<HomeDrawerState?> { null }

@Composable
fun rememberHomeDrawerState(): HomeDrawerState {
    val scope = rememberCoroutineScope()
    return rememberSaveable(saver = HomeDrawerState.saver(scope)) { HomeDrawerState(scope) }
}

/** The panel with [content], over everything under it. Only there while it shows; its pages stay where they were left. */
@Composable
fun HomeDrawer(state: HomeDrawerState, content: @Composable () -> Unit) {
    val density = LocalDensity.current
    val cutout = with(density) { WindowInsets.displayCutout.getLeft(this, LocalLayoutDirection.current).toDp() }
    val fling = with(density) { FLING.toPx() }
    val pages = rememberSaveableStateHolder()
    val showing by remember(state) { derivedStateOf { state.shown > 0f } }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val width = homeDrawerWidth(maxWidth, cutout)
        // Known before it first shows: the finger that pulls it out moves it by this.
        SideEffect { state.width = with(density) { width.toPx() } }
        if (!showing) return@BoxWithConstraints
        BackHandler(onBack = state::close)
        val focus = LocalFocusManager.current
        LaunchedEffect(Unit) { focus.clearFocus() } // the chat's keyboard would stay over it
        // On a phone it takes most of the status bar's width; on wider windows the battery stays over the video.
        if (state.isOpen && width > maxWidth * 0.6f) ThemedStatusBarIcons()
        val closing = Modifier.draggable(
            rememberDraggableState(state::dragBy), Orientation.Horizontal,
            onDragStopped = { velocity -> state.release(velocity, fling) },
        )
        val scrim = MaterialTheme.colorScheme.scrim
        Box(
            Modifier.fillMaxSize()
                .drawBehind { drawRect(scrim, alpha = SCRIM * state.shown) }
                .then(closing)
                .clickable(remember { MutableInteractionSource() }, indication = null, onClickLabel = stringResource(R.string.close), onClick = state::close),
        )
        val title = stringResource(R.string.menu)
        Box(Modifier.width(width).fillMaxHeight().graphicsLayer { translationX = (state.shown - 1f) * size.width }) {
            Surface(
                // (Touches on the panel itself aren't the scrim's.)
                Modifier.fillMaxSize().semantics { paneTitle = title }.pointerInput(Unit) {},
                shape = RoundedCornerShape(topEnd = CORNER, bottomEnd = CORNER),
                color = MaterialTheme.colorScheme.background,
            ) {
                Box(Modifier.windowInsetsPadding(WindowInsets.displayCutout.only(WindowInsetsSides.Left))) {
                    pages.SaveableStateProvider("home") { content() }
                }
            }
            // Swipes on the pages change them, so the panel is pushed back by its edge (the lists' empty margin).
            Box(Modifier.align(Alignment.CenterEnd).width(EDGE).fillMaxHeight().then(closing))
        }
    }
}

/**
 * On the video: a swipe to the right pulls the menu out, along with the finger. With the chat beside the video
 * ([chatBeside]) a swipe to the right hides that chat (chatSwipe), so there the menu's starts on the video's left part.
 *
 * The screen's side itself is Android's Back. Where [fromEdge] is set (landscape), the middle of the left side is the
 * menu's instead; above and below it, Back stays.
 * Put it inside chatSwipe: whichever takes a movement first has it.
 */
@Composable
fun Modifier.homeDrawerSwipe(state: HomeDrawerState?, enabled: Boolean, chatBeside: Boolean, fromEdge: Boolean): Modifier {
    val beside by rememberUpdatedState(chatBeside)
    val place = remember { arrayOfNulls<LayoutCoordinates>(1) }
    if (state == null || !enabled || !state.available) return this
    val density = LocalDensity.current
    val grip = if (!fromEdge) Modifier else Modifier.systemGestureExclusion { box ->
        with(density) { edgeGrip(box.size.width.toFloat(), box.size.height.toFloat(), BACK_EDGE.toPx(), GRIP_HEIGHT.toPx()) }
    }
    return then(grip).onPlaced { place[0] = it }.pointerInput(state, fromEdge) {
        val slop = viewConfiguration.touchSlop
        val fling = FLING.toPx()
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            val at = down.position
            if (beside && at.x > size.width * BESIDE_CHAT_PART) return@awaitEachGesture
            val x = place[0]?.takeIf { it.isAttached }?.let { it.findRootCoordinates().localPositionOf(it, at).x } ?: at.x
            val gripped = fromEdge && edgeGrip(size.width.toFloat(), size.height.toFloat(), BACK_EDGE.toPx(), GRIP_HEIGHT.toPx()).contains(at)
            if (x < BACK_EDGE.toPx() && !gripped) return@awaitEachGesture
            val velocity = VelocityTracker()
            velocity.addPosition(down.uptimeMillis, at)
            var moved = Offset.Zero
            var pulling = false
            var speed = 0f
            try {
                while (true) {
                    val event = awaitPointerEvent()
                    val change = event.changes.firstOrNull { it.id == down.id } ?: return@awaitEachGesture
                    // A second finger is a pinch; a consumed move belongs to someone else (zoomed pan, slider).
                    if (event.changes.count { it.pressed } > 1 || change.isConsumed) return@awaitEachGesture
                    velocity.addPosition(change.uptimeMillis, change.position)
                    if (!change.pressed) {
                        speed = velocity.calculateVelocity().x
                        return@awaitEachGesture
                    }
                    val delta = change.positionChange()
                    moved += delta
                    if (pulling) {
                        change.consume()
                        state.dragBy(delta.x)
                    } else when (InfoSwipe.vertical(moved.x, moved.y, slop)) {
                        null -> Unit
                        true -> return@awaitEachGesture
                        false -> {
                            if (moved.x < 0f) return@awaitEachGesture
                            pulling = true
                            change.consume()
                            state.dragBy(moved.x - slop)
                        }
                    }
                }
            } finally {
                // Also when the touch is taken away half way: never left hanging.
                if (pulling) state.release(speed, fling)
            }
        }
    }
}

/** A phone's width, less where the window is narrower (a strip of the channel stays, to tap it closed), plus the camera's. */
internal fun homeDrawerWidth(window: Dp, cutout: Dp): Dp = minOf(DRAWER_WIDTH + cutout, maxOf(window - KEEP_CLEAR, window * 0.5f))

/** The part of a [width] × [height] video's left side that is the menu's: the middle, as high as Android lets apps have. */
internal fun edgeGrip(width: Float, height: Float, edge: Float, grip: Float): Rect {
    val high = minOf(grip, height)
    return Rect(0f, (height - high) / 2f, minOf(edge, width), (height + high) / 2f)
}

private val DRAWER_WIDTH = 360.dp
private val KEEP_CLEAR = 48.dp
private val CORNER = 20.dp
/** The panel's right margin that pushes it back. */
private val EDGE = 14.dp
/** The strip along the screen's side where Android's Back swipe starts. */
private val BACK_EDGE = 32.dp
/** Android gives an app at most this much of a side. */
private val GRIP_HEIGHT = 200.dp
/** With the chat beside the video, the menu's swipe starts in this part of it. */
private const val BESIDE_CHAT_PART = 0.4f
private const val SCRIM = 0.45f
private val FLING = 400.dp
