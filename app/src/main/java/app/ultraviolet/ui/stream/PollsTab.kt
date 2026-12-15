package app.ultraviolet.ui.stream

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.ultraviolet.R
import app.ultraviolet.twitch.helix.Poll
import app.ultraviolet.ui.common.clock
import app.ultraviolet.twitch.helix.Prediction
import app.ultraviolet.twitch.helix.PredictionEnd

private val POLL_DURATIONS = listOf(60, 120, 180, 300, 600)
private val PREDICTION_WINDOWS = listOf(30, 60, 120, 300, 600)
private val PredictionBlue = Color(0xFF387AFF)
private val PredictionPink = Color(0xFFF5009B)

/** The running (or last) poll and prediction, and forms to start new ones. */
@Composable
internal fun PollsTab(vm: StreamManagerViewModel) {
    val state = vm.polls.collected()
    val now = rememberNow()
    var confirm by rememberSaveable { mutableStateOf<PendingConfirm?>(null) }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (state.loading) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
        item {
            SectionCard(stringResource(R.string.poll_section)) {
                val poll = state.poll
                if (poll != null) PollView(poll, now)
                if (poll?.isActive == true) {
                    OutlinedButton(onClick = { confirm = PendingConfirm.EndPoll }, enabled = !state.busy) { Text(stringResource(R.string.poll_end)) }
                } else {
                    PollForm(enabled = !state.busy, onCreate = vm::createPoll)
                }
            }
        }
        item {
            SectionCard(stringResource(R.string.prediction_section)) {
                val p = state.prediction
                if (p != null) PredictionView(p, now)
                when {
                    p?.status == "ACTIVE" -> FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { confirm = PendingConfirm.LockPrediction }, enabled = !state.busy) {
                            Text(stringResource(R.string.prediction_lock))
                        }
                        OutlinedButton(onClick = { confirm = PendingConfirm.CancelPrediction }, enabled = !state.busy) {
                            Text(stringResource(R.string.prediction_cancel))
                        }
                    }
                    p?.status == "LOCKED" -> {
                        Text(stringResource(R.string.prediction_pick_winner), style = MaterialTheme.typography.labelLarge)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            p.outcomes.forEach { o ->
                                Button(onClick = { confirm = PendingConfirm.Resolve(o.id, o.title) }, enabled = !state.busy) { Text(o.title) }
                            }
                        }
                        OutlinedButton(onClick = { confirm = PendingConfirm.CancelPrediction }, enabled = !state.busy) {
                            Text(stringResource(R.string.prediction_cancel))
                        }
                    }
                    else -> PredictionForm(enabled = !state.busy, onCreate = vm::createPrediction)
                }
            }
        }
    }

    when (val c = confirm) {
        null -> Unit
        PendingConfirm.EndPoll -> ConfirmDialog(
            stringResource(R.string.poll_end),
            stringResource(R.string.poll_end_text),
            stringResource(R.string.poll_end),
            onConfirm = vm::endPoll,
            onDismiss = { confirm = null },
        )
        PendingConfirm.LockPrediction -> ConfirmDialog(
            stringResource(R.string.prediction_lock),
            stringResource(R.string.prediction_lock_text),
            stringResource(R.string.prediction_lock),
            onConfirm = { vm.endPrediction(PredictionEnd.LOCKED) },
            onDismiss = { confirm = null },
        )
        PendingConfirm.CancelPrediction -> ConfirmDialog(
            stringResource(R.string.prediction_cancel),
            stringResource(R.string.prediction_cancel_text),
            stringResource(R.string.prediction_cancel),
            onConfirm = { vm.endPrediction(PredictionEnd.CANCELED) },
            onDismiss = { confirm = null },
        )
        is PendingConfirm.Resolve -> ConfirmDialog(
            stringResource(R.string.prediction_resolve_title),
            stringResource(R.string.prediction_resolve_text, c.title),
            stringResource(R.string.prediction_resolve),
            onConfirm = { vm.endPrediction(PredictionEnd.RESOLVED, c.outcomeId) },
            onDismiss = { confirm = null },
        )
    }
}

/** What the open confirmation dialog would do (saveable, so it survives rotation). */
private sealed interface PendingConfirm : java.io.Serializable {
    data object EndPoll : PendingConfirm
    data object LockPrediction : PendingConfirm
    data object CancelPrediction : PendingConfirm
    data class Resolve(val outcomeId: String, val title: String) : PendingConfirm
}

@Composable
private fun PollView(poll: Poll, now: Long) {
    Text(poll.title, style = MaterialTheme.typography.titleSmall)
    val status = when (poll.status) {
        "ACTIVE" -> poll.endsAt?.let { stringResource(R.string.poll_ends_in, clock((it.toEpochMilli() - now) / 1000)) }
            ?: stringResource(R.string.poll_running)
        "COMPLETED" -> stringResource(R.string.poll_completed)
        "TERMINATED" -> stringResource(R.string.poll_terminated)
        else -> poll.status.lowercase().replaceFirstChar { it.uppercase() }
    }
    Hint(status)
    val total = poll.totalVotes
    poll.choices.forEach { c ->
        Column {
            Row(Modifier.fillMaxWidth()) {
                Text(c.title, Modifier.weight(1f))
                Text(stringResource(R.string.poll_votes, c.votes, percent(c.votes.toLong(), total.toLong())))
            }
            LinearProgressIndicator(progress = { if (total == 0) 0f else c.votes.toFloat() / total }, modifier = Modifier.fillMaxWidth())
        }
    }
}

@Composable
private fun PredictionView(p: Prediction, now: Long) {
    Text(p.title, style = MaterialTheme.typography.titleSmall)
    val status = when (p.status) {
        "ACTIVE" -> p.locksAt?.let { stringResource(R.string.prediction_locks_in, clock((it.toEpochMilli() - now) / 1000)) }
            ?: stringResource(R.string.prediction_open)
        "LOCKED" -> stringResource(R.string.prediction_locked)
        "RESOLVED" -> stringResource(R.string.prediction_resolved)
        "CANCELED" -> stringResource(R.string.prediction_canceled)
        else -> p.status
    }
    Hint(status)
    val totalPoints = p.outcomes.sumOf { it.channelPoints }
    p.outcomes.forEachIndexed { i, o ->
        val color = when {
            o.color == "PINK" -> PredictionPink
            o.color == "BLUE" -> PredictionBlue
            i == 0 -> PredictionBlue
            else -> PredictionPink
        }
        Column {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    if (o.id == p.winningOutcomeId) "✓ ${o.title}" else o.title,
                    Modifier.weight(1f),
                    color = color,
                    fontWeight = if (o.id == p.winningOutcomeId) FontWeight.Bold else null,
                )
                Text(stringResource(R.string.prediction_outcome_stats, o.users, o.channelPoints, percent(o.channelPoints, totalPoints)))
            }
            LinearProgressIndicator(
                progress = { if (totalPoints == 0L) 0f else o.channelPoints.toFloat() / totalPoints },
                color = color,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

private fun percent(part: Long, total: Long): Int = if (total <= 0) 0 else (part * 100 / total).toInt()

@Composable
private fun PollForm(enabled: Boolean, onCreate: (String, List<String>, Int, Int?) -> Unit) {
    var title by rememberSaveable { mutableStateOf("") }
    var choices by rememberSaveable { mutableStateOf(listOf("", "")) }
    var duration by rememberSaveable { mutableIntStateOf(POLL_DURATIONS[1]) }
    var pointsOn by rememberSaveable { mutableStateOf(false) }
    var points by rememberSaveable { mutableStateOf("100") }

    Text(stringResource(R.string.poll_new), style = MaterialTheme.typography.labelLarge)
    OutlinedTextField(
        value = title,
        onValueChange = { title = it.take(60) },
        label = { Text(stringResource(R.string.poll_question)) },
        supportingText = { Text("${title.length}/60") },
        modifier = Modifier.fillMaxWidth(),
    )
    ChoiceFields(choices, max = 5, label = R.string.poll_choice, onChange = { choices = it })
    Text(stringResource(R.string.poll_duration), style = MaterialTheme.typography.labelLarge)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        POLL_DURATIONS.forEach { s -> FilterChip(selected = duration == s, onClick = { duration = s }, label = { Text(clock(s.toLong())) }) }
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Checkbox(checked = pointsOn, onCheckedChange = { pointsOn = it })
        Text(stringResource(R.string.poll_points_voting), Modifier.weight(1f))
    }
    if (pointsOn) NumberField(points, { points = it }, stringResource(R.string.poll_points_per_vote))
    val filled = choices.map { it.trim() }.filter { it.isNotEmpty() }
    Button(
        onClick = {
            // The form stays filled in: it hides while the poll runs and is ready to reuse afterwards.
            onCreate(title, filled, duration, if (pointsOn) points.toIntOrNull()?.coerceIn(1, 1_000_000) else null)
        },
        enabled = enabled && title.isNotBlank() && filled.size >= 2,
    ) { Text(stringResource(R.string.poll_start)) }
}

@Composable
private fun PredictionForm(enabled: Boolean, onCreate: (String, List<String>, Int) -> Unit) {
    var title by rememberSaveable { mutableStateOf("") }
    var outcomes by rememberSaveable { mutableStateOf(listOf("", "")) }
    var window by rememberSaveable { mutableIntStateOf(PREDICTION_WINDOWS[2]) }

    Text(stringResource(R.string.prediction_new), style = MaterialTheme.typography.labelLarge)
    OutlinedTextField(
        value = title,
        onValueChange = { title = it.take(45) },
        label = { Text(stringResource(R.string.prediction_question)) },
        supportingText = { Text("${title.length}/45") },
        modifier = Modifier.fillMaxWidth(),
    )
    ChoiceFields(outcomes, max = 10, label = R.string.prediction_outcome, onChange = { outcomes = it })
    Text(stringResource(R.string.prediction_window), style = MaterialTheme.typography.labelLarge)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        PREDICTION_WINDOWS.forEach { s -> FilterChip(selected = window == s, onClick = { window = s }, label = { Text(clock(s.toLong())) }) }
    }
    val filled = outcomes.map { it.trim() }.filter { it.isNotEmpty() }
    Button(
        onClick = {
            onCreate(title, filled, window)
        },
        enabled = enabled && title.isNotBlank() && filled.size >= 2,
    ) { Text(stringResource(R.string.prediction_start)) }
}

/** 2 to [max] text fields of up to 25 characters (Twitch's limit for poll choices and prediction outcomes). */
@Composable
private fun ChoiceFields(values: List<String>, max: Int, label: Int, onChange: (List<String>) -> Unit) {
    values.forEachIndexed { i, v ->
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                value = v,
                onValueChange = { new -> onChange(values.toMutableList().also { it[i] = new.take(25) }) },
                label = { Text(stringResource(label, i + 1)) },
                singleLine = true,
                modifier = Modifier.weight(1f),
            )
            if (values.size > 2) {
                IconButton(onClick = { onChange(values.toMutableList().also { it.removeAt(i) }) }) {
                    Icon(Icons.Default.Close, stringResource(R.string.poll_remove_choice))
                }
            }
        }
    }
    if (values.size < max) TextButton(onClick = { onChange(values + "") }) { Text(stringResource(R.string.poll_add_choice)) }
}
