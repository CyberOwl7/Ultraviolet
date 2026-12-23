package app.ultraviolet.ui.common

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/** Chips on as many lines as they need. Each comes with room for a finger above and below, so the lines are moved together. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ChipRow(modifier: Modifier = Modifier, content: @Composable () -> Unit) = FlowRow(
    modifier = modifier,
    horizontalArrangement = Arrangement.spacedBy(8.dp),
    verticalArrangement = Arrangement.spacedBy((-8).dp),
    content = { content() },
)

/** A few short choices as chips. [modifier] sets the row's margins (by default those of a settings page). */
@Composable
fun <T> ChipChoices(options: List<T>, selected: T?, onPick: (T) -> Unit, modifier: Modifier = Modifier.padding(horizontal = 16.dp), label: @Composable (T) -> String) {
    ChipRow(modifier.fillMaxWidth()) {
        options.forEach { o -> FilterChip(selected = o == selected, onClick = { onPick(o) }, label = { Text(label(o)) }) }
    }
}
