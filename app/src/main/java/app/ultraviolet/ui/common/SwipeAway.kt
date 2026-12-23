package app.ultraviolet.ui.common

import androidx.compose.animation.core.animate
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlin.math.abs

/**
 * [content] follows a sideways drag; let go far enough (or flung), it slides out and [onAway] is called. For what can
 * also be closed with a button: banners over the chat, the drop pop-up.
 */
@Composable
fun SwipeAway(onAway: () -> Unit, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    var offset by remember { mutableFloatStateOf(0f) }
    var width by remember { mutableIntStateOf(1) }
    val fling = with(LocalDensity.current) { FLING_VELOCITY.toPx() }
    Box(
        modifier.fillMaxWidth()
            .onSizeChanged { width = it.width.coerceAtLeast(1) }
            .draggable(
                rememberDraggableState { delta -> offset += delta },
                Orientation.Horizontal,
                onDragStopped = { velocity ->
                    val at = offset
                    if (swipedAway(at, velocity, width, fling)) {
                        animate(at, if (at > 0f) width.toFloat() else -width.toFloat(), animationSpec = Motion.exit()) { value, _ -> offset = value }
                        onAway()
                        // Still here once it should have faded out (the next poll or raid came right after this one): back
                        // in its place, or that one would never be seen.
                        delay(BACK_AFTER_MS)
                        offset = 0f
                    } else {
                        animate(at, 0f, animationSpec = Motion.move()) { value, _ -> offset = value }
                    }
                },
            )
            .graphicsLayer {
                translationX = offset
                alpha = 1f - (abs(offset) / width).coerceIn(0f, 1f)
            },
    ) { content() }
}

/** Whether something [width] px wide, let go [at] px from its place with [velocity], goes. A fling back keeps it. */
internal fun swipedAway(at: Float, velocity: Float, width: Int, fling: Float): Boolean =
    if (abs(velocity) >= fling) velocity * at > 0f else abs(at) >= width * AWAY_FRACTION

/** Dragged this much of its width, it goes when let go. */
private const val AWAY_FRACTION = 0.3f
private val FLING_VELOCITY = 400.dp
private const val BACK_AFTER_MS = 500L
