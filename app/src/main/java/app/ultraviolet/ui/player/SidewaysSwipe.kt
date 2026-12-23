package app.ultraviolet.ui.player

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.findRootCoordinates
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.unit.dp
import app.ultraviolet.ui.channel.InfoSwipe
import kotlin.math.abs

/**
 * The video beside its chat (landscape): a swipe to the left pulls the chat in, one to the right pushes it out
 * ([onChat]: true to show it). Once per touch, as soon as the finger went far enough: the video changes its size with the
 * chat, which is too much work to do along with the finger.
 *
 * Leaves alone: a swipe that would change nothing, vertical swipes (playerSwipes), a second finger and whatever is
 * consumed (pinch zoom, panning a zoomed picture, sliders), and swipes from the screen's sides, which are Android's Back.
 * Put it outside the tap and zoom layers, so those see each touch first.
 */
@Composable
fun Modifier.chatSwipe(enabled: Boolean, chatShown: Boolean, onChat: (Boolean) -> Unit): Modifier {
    // The detector outlives recompositions: it asks for what is so now.
    val shown by rememberUpdatedState(chatShown)
    val latest by rememberUpdatedState(onChat)
    val place = remember { arrayOfNulls<LayoutCoordinates>(1) }
    if (!enabled) return this
    return onPlaced { place[0] = it }.pointerInput(Unit) {
        val slop = viewConfiguration.touchSlop
        val edge = SIDE_EDGE.toPx()
        val far = SWIPE_AT.toPx()
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            place[0]?.takeIf { it.isAttached }?.let {
                val root = it.findRootCoordinates()
                val x = root.localPositionOf(it, down.position).x
                if (x < edge || x > root.size.width - edge) return@awaitEachGesture
            }
            var moved = Offset.Zero
            var show: Boolean? = null
            var done = false
            while (true) {
                val event = awaitPointerEvent()
                val change = event.changes.firstOrNull { it.id == down.id } ?: return@awaitEachGesture
                if (!change.pressed || event.changes.count { it.pressed } > 1 || change.isConsumed) return@awaitEachGesture
                moved += change.positionChange()
                val wanted = show
                if (wanted == null) {
                    when (InfoSwipe.vertical(moved.x, moved.y, slop)) {
                        null -> continue
                        true -> return@awaitEachGesture
                        false -> if ((moved.x < 0f) == shown) return@awaitEachGesture else show = moved.x < 0f
                    }
                }
                change.consume()
                if (!done && abs(moved.x) >= far && (moved.x < 0f) == show) {
                    done = true
                    latest(moved.x < 0f)
                }
            }
        }
    }
}

/** The strip along the screen's sides where Android's Back swipe starts. */
private val SIDE_EDGE = 32.dp
/** How far the finger goes before the chat comes or goes. */
private val SWIPE_AT = 56.dp
