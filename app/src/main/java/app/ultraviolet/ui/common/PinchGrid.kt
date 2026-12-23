package app.ultraviolet.ui.common

import android.content.Context
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridItemScope
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.edit

/**
 * Pinch to change how many columns (and so rows) a grid shows: spreading two fingers makes the cells bigger
 * (fewer per row), pinching makes them smaller. The cell's minimum width is kept per [key] across restarts.
 * One-finger scrolling and taps are left alone; only two-finger gestures are taken.
 */
@Stable
class PinchGridState internal constructor(
    private val prefs: android.content.SharedPreferences,
    private val key: String,
    private val minDp: Float,
    private val maxDp: Float,
    defaultDp: Float,
) {
    var sizeDp by mutableFloatStateOf(prefs.getFloat(key, defaultDp).coerceIn(minDp, maxDp))
        private set

    val cells: GridCells get() = GridCells.Adaptive(sizeDp.dp)

    internal fun zoom(by: Float) {
        sizeDp = (sizeDp * by).coerceIn(minDp, maxDp)
    }

    internal fun save() = prefs.edit { putFloat(key, sizeDp) }
}

/** Shared by every live-stream card grid, so Following, Browse and categories zoom together. */
const val PINCH_STREAMS = "streams"

@Composable
fun rememberPinchGrid(key: String, defaultDp: Float, minDp: Float, maxDp: Float): PinchGridState {
    val context = LocalContext.current
    return remember(key) {
        PinchGridState(context.getSharedPreferences("grid_zoom", Context.MODE_PRIVATE), key, minDp, maxDp, defaultDp)
    }
}

@Composable
fun rememberStreamGrid(): PinchGridState = rememberPinchGrid(PINCH_STREAMS, defaultDp = 300f, minDp = 150f, maxDp = 720f)

/** The stream-card grid (Following, Browse, a category): [state]'s column width, pinch to resize. */
@Composable
fun StreamGrid(
    state: PinchGridState,
    contentPadding: PaddingValues,
    scroll: LazyGridState = rememberLazyGridState(),
    content: LazyGridScope.() -> Unit,
) {
    LazyVerticalGrid(
        state = scroll,
        columns = state.cells,
        contentPadding = contentPadding,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
        modifier = Modifier.fillMaxSize().pinchGrid(state),
        content = content,
    )
}

/** An item over the grid's whole width: a heading, a note, a row that scrolls sideways. */
fun LazyGridScope.wideItem(key: Any? = null, content: @Composable LazyGridItemScope.() -> Unit) =
    item(key, span = { GridItemSpan(maxLineSpan) }, content = content)

/** [list] as rows over the grid's whole width. */
fun <T> LazyGridScope.wideItems(list: List<T>, key: (T) -> Any, content: @Composable LazyGridItemScope.(T) -> Unit) =
    items(list, key, span = { GridItemSpan(maxLineSpan) }, itemContent = content)

fun Modifier.pinchGrid(state: PinchGridState): Modifier = onPinch(state, state::zoom, state::save)

/**
 * Two fingers spread or pinched: [onZoom] gets each step's factor, [onEnd] comes once all fingers are up. One finger is
 * left alone. [key]: the callbacks' owner, a new one starts over with its callbacks.
 */
fun Modifier.onPinch(key: Any?, onZoom: (Float) -> Unit, onEnd: () -> Unit): Modifier = pointerInput(key) {
    awaitEachGesture {
        awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
        var pinched = false
        do {
            val event = awaitPointerEvent(PointerEventPass.Initial)
            if (event.changes.count { it.pressed } >= 2) {
                val zoom = event.calculateZoom()
                if (zoom != 1f) onZoom(zoom)
                pinched = true
                // Taken before the grid sees it, so two fingers don't also scroll, pull to refresh or press.
                event.changes.forEach { it.consume() }
            } else if (pinched) {
                event.changes.forEach { it.consume() } // the finger left over after a pinch doesn't scroll
            }
        } while (event.changes.any { it.pressed })
        if (pinched) onEnd()
    }
}
