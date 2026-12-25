package app.ultraviolet.ui.mod

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.Inbox
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.ultraviolet.R
import app.ultraviolet.twitch.moderation.SpikeLevel
import app.ultraviolet.twitch.moderation.SpikeStats
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.filled.History
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.RadioButton
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.util.Locale
import kotlin.math.roundToInt

/**
 * The moderator's bar above the chat input: the raid/spike warning with its lockdown, then a row of chips for
 * the moderation view, the chat modes and shield mode. What changes anything asks first. Every chip shows the channel's current state
 * (kept current by channel.moderate events, so changes by other mods show up too).
 */
@Composable
fun ModBar(
    state: ModBarState,
    vm: ChannelModViewModel,
    /** How many of the user's own timeouts and bans can be undone; none: no chip for them. */
    undoable: Int,
    onOpenUndo: () -> Unit,
    /** Opens the moderation view; null: it is on the same page, so no chips for it. */
    onOpenView: ((ModTab) -> Unit)?,
    onOpenLists: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val channel by vm.name.collectAsStateWithLifecycle()
    Column(modifier.fillMaxWidth()) {
        SpikeBanner(state, onLockdown = vm::askLockdown, onLift = vm::askLiftLockdown)
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val s = state.settings
            state.spike?.let { SpikeChip(it) }
            if (state.lockdownBefore != null) {
                AssistChip(
                    onClick = vm::askLiftLockdown,
                    label = { Text(stringResource(R.string.mod_lift_lockdown)) },
                    leadingIcon = { Icon(Icons.Default.LockOpen, null, Modifier.size(18.dp)) },
                )
            }
            if (onOpenView != null) {
                AssistChip(
                    onClick = { onOpenView(ModTab.AutoMod) },
                    label = { Text(stringResource(R.string.mod_queue_chip, state.autoModCount)) },
                    leadingIcon = { Icon(Icons.Default.Inbox, null, Modifier.size(18.dp)) },
                )
                if (state.unbanCount > 0) AssistChip(
                    onClick = { onOpenView(ModTab.UnbanRequests) },
                    label = { Text(stringResource(R.string.mod_unban_chip, state.unbanCount)) },
                )
                AssistChip(
                    onClick = { onOpenView(ModTab.Log) },
                    label = { Text(stringResource(R.string.mod_tab_log)) },
                    leadingIcon = { Icon(Icons.Default.History, null, Modifier.size(18.dp)) },
                )
            }
            if (undoable > 0) {
                AssistChip(
                    onClick = onOpenUndo,
                    label = { Text(stringResource(R.string.mod_undo_chip, undoable)) },
                    leadingIcon = { Icon(Icons.AutoMirrored.Filled.Undo, null, Modifier.size(18.dp)) },
                )
            }
            val context = LocalContext.current
            val anyFollower = stringResource(R.string.mod_followers_any)
            DurationChip(
                on = s?.slowMode == true,
                enabled = s != null && !state.busy,
                label = if (s?.slowMode == true) stringResource(R.string.mod_mode_slow_on, s.slowModeSeconds ?: 0) else stringResource(R.string.mod_mode_slow),
                title = stringResource(R.string.mod_slow_title, channel),
                text = stringResource(R.string.mod_slow_text),
                choices = SLOW_CHOICES,
                now = s?.slowModeSeconds,
                choiceText = { formatDuration(context, it) },
                onSet = vm::setSlow,
            )
            DurationChip(
                on = s?.followerMode == true,
                enabled = s != null && !state.busy,
                label = if (s?.followerMode == true && (s.followerModeMinutes ?: 0) > 0) {
                    stringResource(R.string.mod_mode_followers_on, formatDuration(context, (s.followerModeMinutes ?: 0) * 60))
                } else {
                    stringResource(R.string.mod_mode_followers)
                },
                title = stringResource(R.string.mod_followers_title, channel),
                text = stringResource(R.string.mod_followers_text),
                choices = FOLLOW_CHOICES,
                now = s?.followerModeMinutes,
                choiceText = { if (it == 0) anyFollower else formatDuration(context, it * 60) },
                onSet = vm::setFollowers,
            )
            ToggleChip(s?.subscriberMode, !state.busy, stringResource(R.string.mod_mode_subs)) { vm.askMode(ToggleMode.Subscribers, it) }
            ToggleChip(s?.emoteMode, !state.busy, stringResource(R.string.mod_mode_emotes)) { vm.askMode(ToggleMode.Emotes, it) }
            ToggleChip(s?.uniqueChatMode, !state.busy, stringResource(R.string.mod_mode_unique)) { vm.askMode(ToggleMode.Unique, it) }
            FilterChip(
                selected = state.shield == true,
                onClick = { vm.askShield(state.shield != true) },
                enabled = state.shield != null,
                label = { Text(stringResource(R.string.mod_shield)) },
                leadingIcon = { Icon(Icons.Default.Shield, null, Modifier.size(18.dp)) },
            )
            // Blocked terms, and (own channel) who is banned or timed out: ModLists.kt.
            AssistChip(onClick = onOpenLists, label = { Text(stringResource(R.string.mod_lists)) })
            AssistChip(onClick = vm::askClearChat, label = { Text(stringResource(R.string.mod_clear_chat)) })
        }
    }
}

@Composable
private fun ToggleChip(on: Boolean?, enabled: Boolean, label: String, onChange: (Boolean) -> Unit) {
    FilterChip(selected = on == true, onClick = { onChange(on != true) }, enabled = on != null && enabled, label = { Text(label) })
}

/** A mode with a length: a tap opens a dialog to choose it in, or to turn the mode off. */
@Composable
private fun DurationChip(
    on: Boolean,
    enabled: Boolean,
    label: String,
    title: String,
    text: String,
    choices: List<Int>,
    /** The length set now, or from the last time. */
    now: Int?,
    /** Called with the dialog open only: the bar is drawn again every second while chat moves. */
    choiceText: (Int) -> String,
    /** Null: off. */
    onSet: (Int?) -> Unit,
) {
    var open by rememberSaveable { mutableStateOf(false) }
    FilterChip(selected = on, enabled = enabled, onClick = { open = true }, label = { Text(label) })
    if (open) DurationModeDialog(on, title, text, choices, now, choiceText, onDismiss = { open = false }, onSet = onSet)
}

@Composable
internal fun DurationModeDialog(
    on: Boolean,
    title: String,
    text: String,
    choices: List<Int>,
    now: Int?,
    choiceText: (Int) -> String,
    onDismiss: () -> Unit,
    onSet: (Int?) -> Unit,
) {
    var chosen by rememberSaveable { mutableStateOf(now?.takeIf { on }) }
    // One set elsewhere to a length that isn't among the choices is one of them too.
    val all = remember(choices, now, on) { (choices + listOfNotNull(now?.takeIf { on })).distinct().sorted() }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(text, Modifier.padding(bottom = 8.dp))
                all.forEach { value ->
                    Row(
                        Modifier.fillMaxWidth().clip(MaterialTheme.shapes.small)
                            .selectable(chosen == value, role = Role.RadioButton) { chosen = value }
                            .heightIn(min = 44.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(chosen == value, onClick = null)
                        Text(choiceText(value), Modifier.padding(start = 12.dp))
                    }
                }
            }
        },
        confirmButton = {
            // Nothing is chosen beforehand, or only what is set already: the button never does what wasn't picked here.
            TextButton(onClick = { onDismiss(); onSet(chosen) }, enabled = chosen != null && !(on && chosen == now)) {
                Text(stringResource(if (on) R.string.mod_change else R.string.mod_turn_on), fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            if (on) TextButton(onClick = { onDismiss(); onSet(null) }) { Text(stringResource(R.string.mod_turn_off)) }
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) }
        },
    )
}

@Composable
private fun SpikeChip(stats: SpikeStats) {
    val colors = when (stats.level) {
        SpikeLevel.SUSPICIOUS -> AssistChipDefaults.assistChipColors(
            containerColor = MaterialTheme.colorScheme.errorContainer,
            labelColor = MaterialTheme.colorScheme.onErrorContainer,
        )
        SpikeLevel.RAID, SpikeLevel.BUSY -> AssistChipDefaults.assistChipColors(
            containerColor = MaterialTheme.colorScheme.tertiaryContainer,
            labelColor = MaterialTheme.colorScheme.onTertiaryContainer,
        )
        SpikeLevel.CALM -> AssistChipDefaults.assistChipColors()
    }
    AssistChip(
        onClick = {},
        label = { Text(stringResource(R.string.mod_rate, rate(stats.messagesPerSecond))) },
        leadingIcon = { Icon(Icons.Default.Speed, null, Modifier.size(18.dp)) },
        colors = colors,
    )
}

/**
 * Shown while chat is in a suspicious burst or a raid is arriving: what the detector saw and the lockdown
 * button. Dismissed, it stays away until chat calms down again.
 */
@Composable
private fun SpikeBanner(state: ModBarState, onLockdown: () -> Unit, onLift: () -> Unit) {
    val stats = state.spike ?: return
    var dismissed by remember { mutableStateOf(false) }
    LaunchedEffect(stats.level) { if (stats.level == SpikeLevel.CALM) dismissed = false }
    if (dismissed || (stats.level != SpikeLevel.SUSPICIOUS && stats.level != SpikeLevel.RAID)) return
    val suspicious = stats.level == SpikeLevel.SUSPICIOUS
    Surface(
        color = if (suspicious) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.tertiaryContainer,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 6.dp)) {
            Text(
                if (suspicious) stringResource(R.string.mod_spike_suspicious) else stringResource(R.string.mod_spike_raid, stats.raidFrom.orEmpty()),
                style = MaterialTheme.typography.titleSmall,
            )
            val details = buildList {
                add(stringResource(R.string.mod_spike_rate, rate(stats.messagesPerSecond), rate(stats.baselinePerSecond)))
                stats.firstTimeShare?.let { add(stringResource(R.string.mod_spike_first_time, percent(it))) }
                stats.newAccountShare?.let { add(stringResource(R.string.mod_spike_new_accounts, percent(it))) }
                if (stats.duplicateShare >= 0.2) add(stringResource(R.string.mod_spike_copies, percent(stats.duplicateShare)))
            }
            Text(details.joinToString(" · "), style = MaterialTheme.typography.bodySmall)
            FlowRow {
                if (state.lockdownBefore == null) {
                    Button(onClick = onLockdown) {
                        Icon(Icons.Default.Lock, null, Modifier.size(18.dp))
                        Text(stringResource(R.string.mod_lockdown), Modifier.padding(start = 6.dp))
                    }
                } else {
                    Button(onClick = onLift) { Text(stringResource(R.string.mod_lift_lockdown)) }
                }
                TextButton(onClick = { dismissed = true }) { Text(stringResource(R.string.mod_dismiss)) }
            }
        }
    }
}

private fun rate(perSecond: Double): String = String.format(Locale.getDefault(), "%.1f", perSecond)
private fun percent(share: Double): Int = (share * 100).roundToInt()

private val SLOW_CHOICES = listOf(3, 5, 10, 30, 60, 120)
/** Minutes; 0 = any follower. */
private val FOLLOW_CHOICES = listOf(0, 10, 30, 60, 1440, 10080, 43200)
