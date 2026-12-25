package app.ultraviolet.ui.nav

import androidx.compose.animation.AnimatedContentScope
import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.core.animateFloat
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.layout.findRootCoordinates
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.navigation.NavDeepLink
import androidx.navigation.NavGraphBuilder
import androidx.navigation.compose.composable
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavDestination
import app.ultraviolet.ui.common.Motion

/**
 * How screens come and go (AppNav's NavHost): card slides.
 * - Ordinary screens: the new screen slides in as a card over the old one, the whole width from the right; the old
 *   one drifts a quarter of the way left, under a shadow the card casts ([CardFrame]), so it reads as underneath.
 *   Back reverses it exactly: the top card slides off and the one under it drifts back as the shadow lifts.
 * - A channel screen comes in as two cards over the screen it was opened from (which stays put under it): the
 *   player from the top, the chat from the bottom, meeting where they belong ([ChannelMove], [splitCard]). Leaving,
 *   they part the same way, the player up and the chat down, uncovering the screen under them.
 * Nothing fades: a screen is always whole, moving or still. Both ways use the same duration and easing, so the two
 * screens stay in step. With animations turned off, Compose skips them (see [Motion]).
 * - The back gesture (Android 14+) drives the same movement as the back arrow with the finger. The NavHost takes its
 *   transitions separately ([gestureEnter], [gestureExit]): left out, it shrinks the page in place instead.
 */
class NavMotion(
    private val isChannel: (NavDestination) -> Boolean,
    /** The channel screen shrinks into / grows out of the mini window itself (MiniDock): no slide then. */
    private val handoff: () -> Boolean = { false },
    /** How long the shrink into the mini window still takes when the channel screen leaves (MiniDock.handoffDelayMs). */
    private val handoffDelay: () -> Int = { 0 },
    private val expanding: () -> Boolean = { false },
) {
    private val AnimatedContentTransitionScope<NavBackStackEntry>.toChannel get() = isChannel(targetState.destination)
    private val AnimatedContentTransitionScope<NavBackStackEntry>.fromChannel get() = isChannel(initialState.destination)

    val enter: AnimatedContentTransitionScope<NavBackStackEntry>.() -> EnterTransition = {
        CardMove.byGesture = false
        when {
            toChannel && expanding() -> EnterTransition.None.also { ChannelMove.current = ChannelMove.Mini }
            // The screen itself stays put: its player and chat slide in as cards (splitCard), for as long as the
            // card's own animation runs (CardFrame), which keeps this transition going.
            toChannel -> EnterTransition.None.also { ChannelMove.current = ChannelMove.Split }
            else -> cardIn()
        }
    }

    val exit: AnimatedContentTransitionScope<NavBackStackEntry>.() -> ExitTransition = {
        CardMove.byGesture = false
        when {
            // The channel cards cover this screen: it stays where it is until they are in place.
            toChannel -> ExitTransition.KeepUntilTransitionsFinished
            // A screen opened over the channel screen: the channel screen drifts left whole.
            else -> underOut().also { if (fromChannel) ChannelMove.current = ChannelMove.Whole }
        }
    }

    val popEnter: AnimatedContentTransitionScope<NavBackStackEntry>.() -> EnterTransition = {
        CardMove.byGesture = false
        backEnter()
    }

    val popExit: AnimatedContentTransitionScope<NavBackStackEntry>.() -> ExitTransition = {
        CardMove.byGesture = false
        backExit()
    }

    /** Back by gesture: as [popEnter], following the finger. From either edge the card leaves to the right. */
    val gestureEnter: AnimatedContentTransitionScope<NavBackStackEntry>.(swipeEdge: Int) -> EnterTransition = {
        CardMove.byGesture = true
        backEnter()
    }

    /** Back by gesture: as [popExit], following the finger. */
    val gestureExit: AnimatedContentTransitionScope<NavBackStackEntry>.(swipeEdge: Int) -> ExitTransition = {
        CardMove.byGesture = true
        backExit()
    }

    private fun AnimatedContentTransitionScope<NavBackStackEntry>.backEnter(): EnterTransition =
        when {
            fromChannel -> EnterTransition.None // it was under the channel cards all along
            else -> underIn().also { if (toChannel) ChannelMove.current = ChannelMove.Whole }
        }

    private fun AnimatedContentTransitionScope<NavBackStackEntry>.backExit(): ExitTransition =
        when {
            // Shrinking into the mini window's place (the screen under it is back): once there, it hands over to the
            // mini window, which fades in on top. It shrinks and fades by itself (MinimizeState), which late frames
            // hold up, so this only keeps it on screen, with time to spare: cut to the shrink's own length, a slow
            // start made the screen go before it had arrived.
            fromChannel && handoff() ->
                fadeOut(tween(1, delayMillis = handoffDelay() + Motion.SHORT * 2 + HANDOFF_SPARE_MS)).also { ChannelMove.current = ChannelMove.Mini }
            // Player up, chat down (splitCard); the screen stays until they are off.
            fromChannel -> ExitTransition.KeepUntilTransitionsFinished.also { ChannelMove.current = ChannelMove.Split }
            else -> cardOut()
        }

    /** The new card, from the right edge all the way in. */
    private fun cardIn(): EnterTransition = slideInHorizontally(CardMove.spec()) { w -> w }

    /** The top card leaving to the right (back): the same path as it came in, in the same time. */
    private fun cardOut(): ExitTransition = slideOutHorizontally(CardMove.spec()) { w -> w }

    /** The screen a new card covers: drifts left (the card's shadow darkens it, see [CardFrame]). */
    private fun underOut(): ExitTransition = slideOutHorizontally(CardMove.spec()) { w -> -(w * UNDER_SHIFT).toInt() }

    /** The screen under a leaving card: drifts back from the left. */
    private fun underIn(): EnterTransition = slideInHorizontally(CardMove.spec()) { w -> -(w * UNDER_SHIFT).toInt() }

    private companion object {
        /** How far the covered screen drifts (a quarter of the width): parallax, so the card reads as on top. */
        const val UNDER_SHIFT = 0.25f

        /** How far late frames may hold up the shrink into the mini window before the screen goes anyway. */
        const val HANDOFF_SPARE_MS = 400
    }
}

/**
 * A screen as a card while it moves: rounded corners and a shadow, and a dark veil over what it uncovers (to its
 * left, or above it for a card from the bottom), fading as the card leaves. Still on screen, it is a plain
 * full-screen page. Read from the screen's own enter/exit transition, so it follows a predictive back gesture too.
 */
@Composable
fun AnimatedVisibilityScope.CardFrame(fromBottom: Boolean = false, content: @Composable () -> Unit) {
    val shown = transition.animateFloat(transitionSpec = { CardMove.spec() }, label = "card") { if (it == EnterExitState.Visible) 1f else 0f }
    // Ordinary screens keep a recording of themselves (drawn as they are anyway): the screen a channel card covers
    // is no longer composed, and its last picture is what shows behind the channel while it shrinks into the mini
    // window, instead of an empty page. The channel card draws it behind itself once it is in place.
    val graphics = androidx.compose.ui.platform.LocalGraphicsContext.current
    val recording = if (fromBottom) null else androidx.compose.runtime.remember(graphics) { graphics.createGraphicsLayer() }
    if (recording != null) {
        androidx.compose.runtime.DisposableEffect(recording) { onDispose { Backdrop.retire(recording, graphics) } }
    }
    val settled = fromBottom && transition.currentState == EnterExitState.Visible && transition.targetState == EnterExitState.Visible
    // The channel screen's parts move as cards of their own (splitCard): the screen itself is not a moving card then.
    val arrival = remember(shown) { if (fromBottom) SplitArrival { shown.value } else null }
    val scrim = MaterialTheme.colorScheme.scrim
    val corner = with(LocalDensity.current) { CARD_CORNER.toPx() }
    val elevation = with(LocalDensity.current) { CARD_SHADOW.toPx() }
    Box(
        Modifier.fillMaxSize()
            // Drawn outside the card, over the screen it is uncovering: offscreen while the card is in place.
            .drawBehind {
                val a = shown.value * SCRIM_ALPHA
                if (a <= 0f) return@drawBehind
                when {
                    // Behind the parts, over the screen they uncover.
                    fromBottom && ChannelMove.current == ChannelMove.Split -> drawRect(scrim.copy(alpha = a))
                    fromBottom -> drawRect(scrim.copy(alpha = a), Offset(0f, -size.height), size)
                    else -> drawRect(scrim.copy(alpha = a), Offset(-size.width, 0f), size)
                }
            }
            .graphicsLayer {
                // The channel's parts, or the shrinking window, have corners and a shadow of their own.
                val moving = if (fromBottom && ChannelMove.current != ChannelMove.Whole) 0f else 1f - shown.value
                val r = corner * (moving * 4f).coerceAtMost(1f) // round as soon as it moves, square once in place
                shape = RoundedCornerShape(r)
                clip = r > 0f
                shadowElevation = if (moving > 0f) elevation else 0f
            }
            .then(
                when {
                    recording != null -> Modifier.drawWithContent {
                        recording.record { this@drawWithContent.drawContent() }
                        drawLayer(recording)
                        Backdrop.show(recording)
                    }
                    settled -> Modifier.drawBehind { if (Backdrop.wanted()) Backdrop.current?.let { drawLayer(it) } }
                    else -> Modifier
                },
            ),
    ) {
        if (arrival != null) CompositionLocalProvider(LocalSplitArrival provides arrival) { content() } else content()
    }
}

/** What moves the cards right now: the slide and [CardFrame]'s corners, shadow and veil share its spec. */
private object CardMove {
    /** The back gesture. Set by [NavMotion] with the transition it picks, and kept until the next one. Main thread. */
    var byGesture = false

    fun <T> spec(): FiniteAnimationSpec<T> = if (byGesture) Motion.follow() else Motion.slide()
}

/** How the channel screen comes or goes right now. */
enum class ChannelMove {
    /** As one card, like any other screen. */
    Whole,
    /** Player and chat as two cards ([splitCard]). */
    Split,
    /** Into or out of the mini window (MinimizeState). */
    Mini;

    companion object {
        /** Set by [NavMotion] with the transition it picks, read while drawing. Main thread. */
        var current = Whole
    }
}

/** How far the channel screen's cards are in: 1 in place, 0 off screen. */
fun interface SplitArrival {
    fun progress(): Float
}

val LocalSplitArrival = staticCompositionLocalOf<SplitArrival?> { null }

/**
 * One of the channel screen's two cards: [fromTop] (the player) comes down from above the screen, otherwise (the
 * chat) up from below it, each from just out of sight, so both arrive together; leaving reverses it. Rounded on the
 * edge that moves, with a shadow, while it moves. No-op outside a channel screen's own transition.
 */
@Composable
fun Modifier.splitCard(fromTop: Boolean): Modifier {
    val arrival = LocalSplitArrival.current ?: return this
    val travel = remember { mutableFloatStateOf(0f) }
    val corner = with(LocalDensity.current) { CARD_CORNER.toPx() }
    val elevation = with(LocalDensity.current) { CARD_SHADOW.toPx() }
    return this
        .onPlaced { c ->
            val root = c.findRootCoordinates()
            val top = root.localPositionOf(c, Offset.Zero).y
            travel.floatValue = if (fromTop) top + c.size.height else root.size.height - top
        }
        .graphicsLayer {
            val moving = if (ChannelMove.current == ChannelMove.Split) (1f - arrival.progress()).coerceIn(0f, 1f) else 0f
            translationY = travel.floatValue * moving * if (fromTop) -1f else 1f
            val r = corner * (moving * 4f).coerceAtMost(1f)
            shape = EdgeCard(r, fromTop)
            clip = r > 0f
            shadowElevation = if (moving > 0f) elevation else 0f
        }
}

/**
 * Rounded with [r] on the edge that moves only: the other two corners are pushed out past the card. That keeps all four
 * the same, which the system clips by itself; with two of them square it was a path, cut out anew on every frame.
 */
private class EdgeCard(private val r: Float, private val fromTop: Boolean) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
        val top = if (fromTop) -r else 0f
        val bottom = if (fromTop) size.height else size.height + r
        return Outline.Rounded(RoundRect(0f, top, size.width, bottom, CornerRadius(r, r)))
    }
}

/**
 * The last picture of the screen under the channel card (see [CardFrame]). A recording whose screen is gone is
 * kept while it is the current one and released once another takes its place. Main thread.
 */
object Backdrop {
    var current: androidx.compose.ui.graphics.layer.GraphicsLayer? = null
        private set

    /** Channel screens asking for it, latest last (one opened from another stacks on it). */
    private val wishes = ArrayList<() -> Boolean>()

    /** Whether the channel screen shows what's under it right now (it is shrinking into the mini window); read in draw. */
    fun wanted(): Boolean = wishes.lastOrNull()?.invoke() == true

    /** The channel screen on top asks with [wish] until the returned function is called. */
    fun want(wish: () -> Boolean): () -> Unit {
        wishes += wish
        return { wishes.remove(wish) }
    }
    private var orphan: androidx.compose.ui.graphics.layer.GraphicsLayer? = null
    private var orphanOwner: androidx.compose.ui.graphics.GraphicsContext? = null

    internal fun show(layer: androidx.compose.ui.graphics.layer.GraphicsLayer) {
        if (current === layer) return
        current = layer
        orphan?.takeIf { it !== layer }?.let { o -> orphanOwner?.releaseGraphicsLayer(o) }
        orphan = null
        orphanOwner = null
    }

    internal fun retire(layer: androidx.compose.ui.graphics.layer.GraphicsLayer, owner: androidx.compose.ui.graphics.GraphicsContext) {
        if (current === layer) {
            orphan?.takeIf { it !== layer }?.let { o -> orphanOwner?.releaseGraphicsLayer(o) }
            orphan = layer
            orphanOwner = owner
        } else {
            owner.releaseGraphicsLayer(layer)
        }
    }
}

/** [composable] with the screen drawn as a [CardFrame]. */
inline fun <reified T : Any> NavGraphBuilder.cardScreen(
    deepLinks: List<NavDeepLink> = emptyList(),
    fromBottom: Boolean = false,
    noinline content: @Composable AnimatedContentScope.(NavBackStackEntry) -> Unit,
) {
    composable<T>(deepLinks = deepLinks) { entry ->
        val scope = this
        CardFrame(fromBottom) { scope.content(entry) }
    }
}

private val CARD_CORNER = 28.dp
private val CARD_SHADOW = 16.dp
/** How dark the uncovered screen is while the card covers it. */
private const val SCRIM_ALPHA = 0.32f
