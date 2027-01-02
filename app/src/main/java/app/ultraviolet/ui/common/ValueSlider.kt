package app.ultraviolet.ui.common

import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription

/**
 * A slider for the value called [name], which now reads [shown]: a screen reader says both (Material's own says only
 * "66 percent"). [onValueChange] while it is dragged, [onDone] when it is let go.
 */
@OptIn(ExperimentalMaterial3Api::class) // SliderState
@Composable
fun ValueSlider(
    name: String,
    shown: String,
    value: Float,
    onValueChange: (Float) -> Unit,
    onDone: () -> Unit,
    modifier: Modifier = Modifier,
    range: ClosedFloatingPointRange<Float> = 0f..1f,
    steps: Int = 0,
) {
    val state = remember(range, steps) { SliderState(value = value, steps = steps, trackRange = range) }
    LaunchedEffect(state, value) { state.value = value }
    Slider(
        state = state,
        onValueChange = {
            state.value = it
            onValueChange(it)
        },
        onValueChangeFinished = onDone,
        modifier = modifier.semantics {
            contentDescription = name
            stateDescription = shown
        },
    )
}
