package app.ultraviolet.ui.stream

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.ultraviolet.R
import app.ultraviolet.twitch.helix.CustomReward
import app.ultraviolet.twitch.helix.Redemption
import app.ultraviolet.twitch.helix.RewardDraft
import java.time.Instant

/** Which reward the editor dialog is open for. */
private data class EditorTarget(val rewardId: String?, val draft: RewardDraft)

/**
 * The redemption queue and the channel's custom rewards. Twitch only lets an app fulfil/refund redemptions of,
 * and edit, rewards created with the same Client ID, so rewards made on twitch.tv are shown read-only with a way
 * to recreate them here.
 */
@Composable
internal fun RewardsTab(vm: StreamManagerViewModel) {
    val state = vm.rewards.collected()
    var editor by remember { mutableStateOf<EditorTarget?>(null) }
    var deleteReward by remember { mutableStateOf<CustomReward?>(null) }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (state.loading) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
        state.unavailable?.let { reason ->
            item {
                SectionCard(stringResource(R.string.rewards_unavailable)) {
                    Text(reason.resolve())
                    TextButton(onClick = { vm.loadRewards() }) { Text(stringResource(R.string.stream_retry)) }
                }
            }
            return@LazyColumn
        }
        item {
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)) {
                Text(stringResource(R.string.rewards_explainer), Modifier.padding(16.dp), style = MaterialTheme.typography.bodyMedium)
            }
        }

        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    stringResource(R.string.rewards_queue, state.queue.size),
                    Modifier.weight(1f),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                )
                TextButton(onClick = { vm.loadRewards() }, enabled = !state.loading) { Text(stringResource(R.string.stream_refresh)) }
            }
        }
        if (state.queue.isEmpty() && !state.loading) item { Hint(stringResource(R.string.rewards_queue_empty)) }
        items(state.queue, key = { "r-" + it.id }) { r ->
            RedemptionCard(
                r,
                manageable = r.reward.id in state.manageable,
                busy = r.id in state.busy,
                onFulfil = { vm.resolveRedemption(r, refund = false) },
                onRefund = { vm.resolveRedemption(r, refund = true) },
                onDismiss = { vm.dismissRedemption(r) },
            )
        }

        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    stringResource(R.string.rewards_list),
                    Modifier.weight(1f),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                )
                Button(onClick = { editor = EditorTarget(null, RewardDraft(title = "", cost = 100)) }) {
                    Text(stringResource(R.string.rewards_new))
                }
            }
        }
        items(state.rewards, key = { "c-" + it.id }) { reward ->
            RewardCard(
                reward,
                manageable = reward.id in state.manageable,
                onEdit = { editor = EditorTarget(reward.id, reward.toDraft()) },
                onPause = { vm.setRewardPaused(reward, !reward.isPaused) },
                onDelete = { deleteReward = reward },
                onCopy = { editor = EditorTarget(null, reward.toDraft().copy(isPaused = false)) },
            )
        }
    }

    editor?.let { target ->
        RewardEditor(
            target,
            onSave = { draft -> vm.saveReward(target.rewardId, draft) },
            onDismiss = { editor = null },
        )
    }
    deleteReward?.let { reward ->
        ConfirmDialog(
            stringResource(R.string.rewards_delete),
            stringResource(R.string.rewards_delete_text, reward.title),
            stringResource(R.string.stream_delete),
            onConfirm = { vm.deleteReward(reward) },
            onDismiss = { deleteReward = null },
        )
    }
}

@androidx.compose.runtime.Composable
internal fun localTime(iso: String): String {
    val context = androidx.compose.ui.platform.LocalContext.current
    return runCatching { app.ultraviolet.settings.AppDateTime.time(context, Instant.parse(iso).toEpochMilli()) }.getOrDefault("")
}

@Composable
private fun RedemptionCard(
    r: Redemption,
    manageable: Boolean,
    busy: Boolean,
    onFulfil: () -> Unit,
    onRefund: () -> Unit,
    onDismiss: () -> Unit,
) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row {
                Text(r.reward.title, Modifier.weight(1f), fontWeight = FontWeight.Bold)
                Text(localTime(r.redeemedAt), style = MaterialTheme.typography.bodySmall)
            }
            Text(stringResource(R.string.rewards_redeemed_by, r.userName.ifEmpty { r.userLogin }, r.reward.cost))
            if (r.userInput.isNotBlank()) Text("“${r.userInput}”", style = MaterialTheme.typography.bodyLarge)
            if (manageable) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = onFulfil, enabled = !busy) { Text(stringResource(R.string.rewards_fulfil)) }
                    OutlinedButton(onClick = onRefund, enabled = !busy) { Text(stringResource(R.string.rewards_refund)) }
                }
            } else {
                Hint(stringResource(R.string.rewards_other_app_redemption))
                TextButton(onClick = onDismiss) { Text(stringResource(R.string.rewards_dismiss)) }
            }
        }
    }
}

@Composable
private fun RewardCard(
    reward: CustomReward,
    manageable: Boolean,
    onEdit: () -> Unit,
    onPause: () -> Unit,
    onDelete: () -> Unit,
    onCopy: () -> Unit,
) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row {
                Text(reward.title, Modifier.weight(1f), fontWeight = FontWeight.Bold)
                Text(stringResource(R.string.rewards_cost, reward.cost))
            }
            val flags = buildList {
                add(stringResource(if (manageable) R.string.rewards_made_here else R.string.rewards_made_elsewhere))
                if (!reward.isEnabled) add(stringResource(R.string.rewards_disabled))
                if (reward.isPaused) add(stringResource(R.string.rewards_paused))
                if (reward.skipQueue) add(stringResource(R.string.rewards_skips_queue))
            }
            Hint(flags.joinToString(" · "))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (manageable) {
                    TextButton(onClick = onEdit) { Text(stringResource(R.string.rewards_edit)) }
                    TextButton(onClick = onPause) {
                        Text(stringResource(if (reward.isPaused) R.string.rewards_resume else R.string.rewards_pause))
                    }
                    TextButton(onClick = onDelete) { Text(stringResource(R.string.stream_delete)) }
                } else {
                    TextButton(onClick = onCopy) { Text(stringResource(R.string.rewards_copy)) }
                }
            }
        }
    }
}

/** Create or edit a reward. Empty limit fields turn that limit off. */
@Composable
private fun RewardEditor(target: EditorTarget, onSave: (RewardDraft) -> Unit, onDismiss: () -> Unit) {
    val d = target.draft
    var title by rememberSaveable { mutableStateOf(d.title) }
    var cost by rememberSaveable { mutableStateOf(d.cost.toString()) }
    var prompt by rememberSaveable { mutableStateOf(d.prompt) }
    var input by rememberSaveable { mutableStateOf(d.userInputRequired) }
    var enabled by rememberSaveable { mutableStateOf(d.isEnabled) }
    var skipQueue by rememberSaveable { mutableStateOf(d.skipQueue) }
    var cooldown by rememberSaveable { mutableStateOf(d.cooldownSeconds?.toString().orEmpty()) }
    var perStream by rememberSaveable { mutableStateOf(d.maxPerStream?.toString().orEmpty()) }
    var perUser by rememberSaveable { mutableStateOf(d.maxPerUserPerStream?.toString().orEmpty()) }
    val costValue = cost.toLongOrNull()?.takeIf { it in 1..1_000_000_000 }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(if (target.rewardId == null) R.string.rewards_new else R.string.rewards_edit)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                if (target.rewardId == null && d.title.isNotEmpty()) Hint(stringResource(R.string.rewards_copy_hint))
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it.take(45) },
                    label = { Text(stringResource(R.string.rewards_field_title)) },
                    singleLine = true,
                    supportingText = { Text("${title.length}/45") },
                )
                NumberField(cost, { cost = it }, stringResource(R.string.rewards_field_cost))
                OutlinedTextField(
                    value = prompt,
                    onValueChange = { prompt = it.take(200) },
                    label = { Text(stringResource(R.string.rewards_field_prompt)) },
                )
                SwitchRow(stringResource(R.string.rewards_field_input), input) { input = it }
                SwitchRow(stringResource(R.string.rewards_field_enabled), enabled) { enabled = it }
                SwitchRow(stringResource(R.string.rewards_field_skip_queue), skipQueue) { skipQueue = it }
                NumberField(cooldown, { cooldown = it }, stringResource(R.string.rewards_field_cooldown))
                NumberField(perStream, { perStream = it }, stringResource(R.string.rewards_field_per_stream))
                NumberField(perUser, { perUser = it }, stringResource(R.string.rewards_field_per_user))
                Hint(stringResource(R.string.rewards_limits_hint))
            }
        },
        confirmButton = {
            TextButton(
                enabled = title.isNotBlank() && costValue != null,
                onClick = {
                    onDismiss()
                    onSave(
                        d.copy(
                            title = title.trim(),
                            cost = costValue ?: d.cost,
                            prompt = prompt.trim(),
                            userInputRequired = input,
                            isEnabled = enabled,
                            skipQueue = skipQueue,
                            cooldownSeconds = cooldown.toLongOrNull()?.takeIf { it > 0 },
                            maxPerStream = perStream.toLongOrNull()?.takeIf { it > 0 },
                            maxPerUserPerStream = perUser.toLongOrNull()?.takeIf { it > 0 },
                        ),
                    )
                },
            ) { Text(stringResource(R.string.save)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

@Composable
internal fun SwitchRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = onChange)
    }
}
