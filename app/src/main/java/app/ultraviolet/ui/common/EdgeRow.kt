package app.ultraviolet.ui.common

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** The side margins of the start screen's lists. */
private val MARGIN = 16.dp

/**
 * A row that scrolls sideways in one of the start screen's lists. It lines up with the rest of the list but reaches
 * over its margins, so what scrolls slides off at the screen's edge instead of being cut short of it.
 */
@Composable
fun EdgeRow(modifier: Modifier = Modifier, gap: Dp = 8.dp, content: LazyListScope.() -> Unit) = LazyRow(
    modifier = modifier.layout { measurable, constraints ->
        val margin = MARGIN.roundToPx()
        val width = constraints.maxWidth + 2 * margin
        val row = measurable.measure(constraints.copy(minWidth = width, maxWidth = width))
        layout(constraints.maxWidth, row.height) { row.place(-margin, 0) }
    },
    contentPadding = PaddingValues(horizontal = MARGIN),
    horizontalArrangement = Arrangement.spacedBy(gap),
    content = content,
)
