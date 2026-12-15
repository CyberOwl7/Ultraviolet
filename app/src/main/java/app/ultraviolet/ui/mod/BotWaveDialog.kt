package app.ultraviolet.ui.mod

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.ultraviolet.R

/**
 * "Ban everyone who sent this": the accounts that posted the same text in the last minute (bot copies with
 * invisible characters or counters included), all ticked; untick the ones to spare, confirm, watch the progress.
 */
@Composable
fun BotWaveDialog(state: BotWaveState, vm: ChannelModViewModel) {
    var reason by rememberSaveable { mutableStateOf("") }
    val running = state.progress != null && state.result == null
    AlertDialog(
        onDismissRequest = { if (!running) vm.closeBotWave() },
        title = { Text(stringResource(R.string.mod_wave_title)) },
        text = {
            Column {
                Text("“${state.text}”", maxLines = 3, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
                val result = state.result
                val progress = state.progress
                when {
                    result != null -> {
                        Text(
                            pluralStringResource(R.plurals.mod_wave_done, result.banned.size, result.banned.size),
                            modifier = Modifier.padding(top = 8.dp),
                        )
                        if (result.failed.isNotEmpty()) {
                            val context = LocalContext.current
                            val names = state.matches.associate { it.userId to it.displayName }
                            result.failed.forEach { (id, error) ->
                                Text(
                                    stringResource(R.string.mod_wave_failed_one, names[id] ?: id, describe(context, error)),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.error,
                                )
                            }
                        }
                    }
                    progress != null -> {
                        LinearProgressIndicator(
                            progress = { if (progress.total == 0) 0f else progress.done / progress.total.toFloat() },
                            modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
                        )
                        Text(
                            if (progress.waitingForRateLimit) stringResource(R.string.mod_wave_rate_limited, progress.done, progress.total)
                            else stringResource(R.string.mod_wave_progress, progress.done, progress.total),
                            modifier = Modifier.padding(top = 6.dp),
                        )
                    }
                    state.matches.isEmpty() -> Text(stringResource(R.string.mod_wave_nobody), modifier = Modifier.padding(top = 8.dp))
                    else -> {
                        Text(
                            pluralStringResource(R.plurals.mod_wave_found, state.matches.size, state.matches.size),
                            modifier = Modifier.padding(vertical = 8.dp),
                        )
                        LazyColumn(Modifier.heightIn(max = 280.dp)) {
                            items(state.matches, key = { it.userId }) { m ->
                                Row(
                                    Modifier.fillMaxWidth().clickable { vm.toggleBotWave(m.userId) },
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Checkbox(checked = m.userId in state.selected, onCheckedChange = { vm.toggleBotWave(m.userId) })
                                    Text(m.displayName, Modifier.weight(1f), fontWeight = FontWeight.Medium)
                                    if (m.count > 1) Text("×${m.count}", style = MaterialTheme.typography.labelMedium)
                                }
                            }
                        }
                        OutlinedTextField(
                            value = reason,
                            onValueChange = { reason = it.take(500) },
                            label = { Text(stringResource(R.string.mod_reason_optional)) },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                        )
                    }
                }
            }
        },
        confirmButton = {
            when {
                state.result != null -> TextButton(onClick = vm::closeBotWave) { Text(stringResource(R.string.mod_done)) }
                running -> {}
                state.matches.isNotEmpty() -> TextButton(onClick = { vm.runBotWave(reason) }, enabled = state.selected.isNotEmpty()) {
                    Text(pluralStringResource(R.plurals.mod_wave_ban, state.selected.size, state.selected.size), fontWeight = FontWeight.Bold)
                }
                else -> TextButton(onClick = vm::closeBotWave) { Text(stringResource(R.string.mod_done)) }
            }
        },
        dismissButton = {
            if (state.result == null) {
                TextButton(onClick = vm::closeBotWave) { Text(stringResource(if (running) R.string.mod_stop else R.string.cancel)) }
            }
        },
    )
}
