package app.ultraviolet.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.ultraviolet.R
import app.ultraviolet.streaks.StreakPrefs
import kotlin.math.roundToInt

/** Settings › Watch streak: the auto-lurk list, each channel with its lurk priority and a button to take it off. */
@Composable
internal fun LurkPriorityList(prefs: StreakPrefs, onPercent: (id: String, percent: Int) -> Unit, onRemove: (id: String, login: String) -> Unit) {
    if (prefs.lurkChannels.isEmpty()) return Hint(stringResource(R.string.settings_lurk_list_none))
    Label(stringResource(R.string.lurk_priority), stringResource(R.string.lurk_priority_summary))
    prefs.lurkChannels.forEach { channel ->
        key(channel.id) {
            LurkPrioritySlider(channel.login, prefs.lurkPercent(channel.id), { onPercent(channel.id, it) }, Modifier.padding(start = 16.dp, end = 4.dp)) {
                IconButton(onClick = { onRemove(channel.id, channel.login) }) {
                    Icon(Icons.Default.Close, stringResource(R.string.settings_lurk_list_remove, channel.login))
                }
            }
        }
    }
}

/** The lurk priority of the channel called [name], opened from its menu; each change is saved as the slider is let go. */
@Composable
fun LurkPriorityDialog(name: String, percent: Int, onPercent: (Int) -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.lurk_priority)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                LurkPrioritySlider(name, percent, onPercent)
                Text(stringResource(R.string.lurk_priority_summary), style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 8.dp))
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.close)) } },
    )
}

/** [name] with its [percent] over a slider in steps of ten; [end] goes after the percentage. */
@Composable
private fun LurkPrioritySlider(name: String, percent: Int, onPercent: (Int) -> Unit, modifier: Modifier = Modifier, end: @Composable () -> Unit = {}) {
    // A local value while dragging, saved when let go.
    var value by remember(percent) { mutableIntStateOf(percent) }
    val shown = if (value == 0) stringResource(R.string.lurk_priority_streak_only) else stringResource(R.string.lurk_priority_percent, value)
    val label = stringResource(R.string.lurk_priority_of, name)
    Column(modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(name, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            Text(shown, style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(start = 12.dp).widthIn(min = 40.dp))
            end()
        }
        Slider(
            value = value.toFloat(),
            onValueChange = { value = (it / STEP).roundToInt() * STEP },
            onValueChangeFinished = { onPercent(value) },
            valueRange = 0f..100f,
            steps = 100 / STEP - 1,
            modifier = Modifier.padding(end = 12.dp).semantics { contentDescription = label; stateDescription = shown },
        )
    }
}

private const val STEP = 10
