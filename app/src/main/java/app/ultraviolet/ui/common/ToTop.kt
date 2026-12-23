package app.ultraviolet.ui.common

import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.staticCompositionLocalOf
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.filter

/** The start screen's tabs tapped while their page is already open: its list goes back to the top. */
@Stable
class ToTop {
    private val taps = MutableSharedFlow<Any>(extraBufferCapacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    /** Sends [page]'s list to its top. */
    fun go(page: Any) {
        taps.tryEmit(page)
    }

    internal suspend fun follow(page: Any, list: ScrollableState) {
        taps.filter { it == page }.collectLatest {
            // From far down, a jump to near the top first: gliding past hundreds of cards would load all their previews.
            when (list) {
                is LazyGridState -> {
                    if (list.firstVisibleItemIndex > NEAR) list.scrollToItem(NEAR)
                    list.animateScrollToItem(0)
                }
                is LazyListState -> {
                    if (list.firstVisibleItemIndex > NEAR) list.scrollToItem(NEAR)
                    list.animateScrollToItem(0)
                }
            }
        }
    }

    private companion object {
        const val NEAR = 6
    }
}

/** Null outside the start screen: pages shown on their own have no tab. */
val LocalToTop = staticCompositionLocalOf<ToTop?> { null }

/** [list] goes to its top when the tab of [page] is tapped again. */
@Composable
fun ToTopEffect(page: Any, list: ScrollableState) {
    val top = LocalToTop.current ?: return
    LaunchedEffect(top, page, list) { top.follow(page, list) }
}
