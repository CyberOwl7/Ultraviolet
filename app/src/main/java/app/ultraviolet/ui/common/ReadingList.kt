package app.ultraviolet.ui.common

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.coerceAtLeast
import androidx.compose.ui.unit.dp

/** The most a column of rows or text takes: on a tablet, a row's name and its switch were a screen's width apart. */
val READING_WIDTH = 720.dp

/**
 * A list of rows (settings, queues, cards of a form): a LazyColumn that stays at most [READING_WIDTH] wide in the
 * middle of a wide window. Its empty sides scroll it too.
 */
@Composable
fun ReadingList(
    modifier: Modifier = Modifier,
    state: LazyListState = rememberLazyListState(),
    contentPadding: PaddingValues = PaddingValues(0.dp),
    verticalArrangement: Arrangement.Vertical = Arrangement.Top,
    content: LazyListScope.() -> Unit,
) = BoxWithConstraints(modifier, propagateMinConstraints = true) {
    val side = readingSide(maxWidth)
    val direction = LocalLayoutDirection.current
    LazyColumn(
        state = state,
        contentPadding = PaddingValues(
            start = contentPadding.calculateStartPadding(direction) + side,
            top = contentPadding.calculateTopPadding(),
            end = contentPadding.calculateEndPadding(direction) + side,
            bottom = contentPadding.calculateBottomPadding(),
        ),
        verticalArrangement = verticalArrangement,
        content = content,
    )
}

/** The room left on each side of a [READING_WIDTH] column in [width]. */
internal fun readingSide(width: Dp): Dp = ((width - READING_WIDTH) / 2).coerceAtLeast(0.dp)
