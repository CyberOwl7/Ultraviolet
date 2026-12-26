package app.ultraviolet.ui.streaks

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.EventBusy
import androidx.compose.material.icons.filled.HeartBroken
import androidx.compose.material.icons.filled.LocalFireDepartment
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.ultraviolet.R
import app.ultraviolet.settings.AppDateTime
import app.ultraviolet.streaks.KnownStreak
import app.ultraviolet.streaks.StreakRecord
import app.ultraviolet.streaks.StreakStatus
import app.ultraviolet.ui.chat.StreakChip
import app.ultraviolet.ui.chat.streakExplanation
import app.ultraviolet.ui.common.Avatar
import app.ultraviolet.ui.common.ChannelRow
import app.ultraviolet.ui.common.ChipChoices
import app.ultraviolet.ui.common.ConfirmDialog
import app.ultraviolet.ui.common.EmptyState
import app.ultraviolet.ui.common.ErrorNote
import app.ultraviolet.ui.common.FullScreenDialog
import app.ultraviolet.ui.common.Loading
import app.ultraviolet.ui.common.MenuEntry
import app.ultraviolet.ui.common.QuietNote
import app.ultraviolet.ui.nav.LocalAppActions
import app.ultraviolet.ui.settings.Heading
import app.ultraviolet.ui.settings.Hint
import app.ultraviolet.ui.stats.Big
import app.ultraviolet.ui.theme.Flame

private enum class StreaksTab(val label: Int) { Now(R.string.streaks_tab_now), History(R.string.streaks_tab_history) }

/** Home menu entry. */
@Composable
fun WatchStreaksMenuItem(close: () -> Unit, onOpen: () -> Unit) {
    MenuEntry(R.string.streaks_title, Icons.Default.LocalFireDepartment) { close(); onOpen() }
}

/**
 * All watch streaks: where each stands now, what happened to them by day, and one channel's on its own ([channelId]:
 * opened for that one, from its stream). [onLeave]: something of it was opened, so what is under it goes too.
 */
@Composable
fun WatchStreaksDialog(onDismiss: () -> Unit, channelId: String? = null, onLeave: () -> Unit = onDismiss, vm: WatchStreaksViewModel = hiltViewModel()) {
    val records by vm.records.collectAsStateWithLifecycle()
    val live by vm.liveIds.collectAsStateWithLifecycle()
    val avatars by vm.avatars.collectAsStateWithLifecycle()
    val refreshing by vm.refreshing.collectAsStateWithLifecycle()
    val message by vm.message.collectAsStateWithLifecycle()
    val video by vm.openVideo.collectAsStateWithLifecycle()
    var tab by rememberSaveable { mutableStateOf(StreaksTab.Now) }
    var selected by rememberSaveable { mutableStateOf(channelId) }
    val actions = LocalAppActions.current
    LaunchedEffect(Unit) { vm.refresh() }
    LaunchedEffect(video) {
        video?.let {
            vm.videoOpened()
            onLeave()
            actions.openVideo(it)
        }
    }
    val record = selected?.let { id -> records?.firstOrNull { it.channelId == id } }
    FullScreenDialog(
        stringResource(R.string.streaks_title),
        onDismiss,
        onBack = if (selected != null) ({ selected = null }) else null,
    ) {
        // In the window: outside it, the back button would never get here.
        BackHandler(enabled = selected != null && channelId == null) { selected = null }
        StreaksContent(
            records, record, selected != null, live, avatars, refreshing, message, vm.hasTwitchLogin, tab,
            onTab = { tab = it },
            onSelect = { selected = it.channelId },
            onRefresh = { vm.refresh(force = true) },
            onSave = vm::save,
            onOpen = { r, isLive ->
                r.login?.let {
                    onLeave()
                    if (isLive) actions.watchChannel(it) else actions.openProfile(it)
                }
            },
            onLogin = { onLeave(); actions.openWebLogin() },
            onClear = { vm.clearHistory() },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun StreaksContent(
    records: List<StreakRecord>?,
    /** The channel looked at on its own. */
    record: StreakRecord?,
    single: Boolean,
    live: Set<String>?,
    avatars: Map<String, String>,
    refreshing: Boolean,
    message: String?,
    hasLogin: Boolean,
    tab: StreaksTab,
    onTab: (StreaksTab) -> Unit,
    onSelect: (StreakRecord) -> Unit,
    onRefresh: () -> Unit,
    onSave: (StreakRecord) -> Unit,
    onOpen: (StreakRecord, live: Boolean) -> Unit,
    onLogin: () -> Unit,
    onClear: () -> Unit,
) {
    var confirmClear by remember { mutableStateOf(false) }
    if (!single) ChipChoices(StreaksTab.entries, tab, onTab) { stringResource(it.label) }
    // Each part of the window keeps its own place in its list.
    val nowScroll = rememberLazyListState()
    val historyScroll = rememberLazyListState()
    val channelScroll = rememberLazyListState()
    val history = remember(records) { records?.let { historyByDay(it) }.orEmpty() }
    val groups = remember(records) { records?.let(StreakGroup::list).orEmpty() }
    PullToRefreshBox(refreshing && records != null, onRefresh, Modifier.fillMaxSize()) {
        LazyColumn(Modifier.fillMaxSize(), state = if (single) channelScroll else if (tab == StreaksTab.Now) nowScroll else historyScroll) {
            if (message != null) item { ErrorNote(message, onRefresh, Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) }
            when {
                records == null -> item { Loading() }
                single -> {
                    if (record == null) item { QuietNote(stringResource(R.string.streaks_channel_empty)) }
                    else channelStreak(record, live?.contains(record.channelId) == true, avatars[record.channelId], onSave, onOpen)
                }
                tab == StreaksTab.Now -> {
                    if (!hasLogin) item { LoginNote(onLogin) }
                    if (records.isEmpty()) {
                        if (hasLogin) item { EmptyState(Icons.Default.LocalFireDepartment, stringResource(R.string.streaks_empty_title), stringResource(R.string.streaks_empty)) }
                    } else {
                        item { Totals(records) }
                        groups.forEach { (group, list) ->
                            item(key = group.name) { Heading(stringResource(group.title)) }
                            items(list, key = { it.channelId }) { r -> StreakRow(r, avatars[r.channelId], onClick = { onSelect(r) }, onSave = { onSave(r) }) }
                        }
                        item { Hint(stringResource(R.string.streaks_source)) }
                    }
                }
                history.isEmpty() -> item { EmptyState(Icons.Default.LocalFireDepartment, null, stringResource(R.string.streaks_history_empty)) }
                else -> {
                    history.forEach { (day, lines) ->
                        item(key = day.toString()) { Heading(AppDateTime.dayAndDate(LocalContext.current, lines.first().event.atMillis)) }
                        items(lines, key = { "${it.record.channelId}:${it.index}" }) { line ->
                            ChannelRow(
                                channelName(line.record), historyText(line), avatars[line.record.channelId],
                                onClick = { onSelect(line.record) },
                                modifier = Modifier.padding(horizontal = 12.dp),
                                trailing = { EventEnd(line) },
                            )
                        }
                    }
                    item { Hint(stringResource(R.string.streaks_history_source)) }
                    item { TextButton(onClick = { confirmClear = true }, modifier = Modifier.padding(horizontal = 4.dp)) { Text(stringResource(R.string.streaks_clear)) } }
                }
            }
        }
    }
    if (confirmClear) {
        ConfirmDialog(
            stringResource(R.string.streaks_clear),
            stringResource(R.string.streaks_clear_text),
            stringResource(R.string.streaks_clear_confirm),
            onConfirm = onClear,
            onDismiss = { confirmClear = false },
        )
    }
}

@Composable
private fun channelName(r: StreakRecord): String = r.name ?: stringResource(R.string.streaks_unknown_channel)

@Composable
private fun LoginNote(onLogin: () -> Unit) {
    Column(Modifier.fillMaxWidth()) {
        Hint(stringResource(R.string.streaks_no_login))
        TextButton(onClick = onLogin, modifier = Modifier.padding(horizontal = 4.dp)) { Text(stringResource(R.string.web_login_button)) }
    }
}

@Composable
private fun Totals(records: List<StreakRecord>) {
    val counts = records.mapNotNull { it.count }
    Row(Modifier.fillMaxWidth().padding(16.dp)) {
        Big(counts.size.toString(), pluralStringResource(R.plurals.streaks_active, counts.size))
        Big((counts.maxOrNull() ?: 0).toString(), stringResource(R.string.streaks_longest_now))
        Big((records.mapNotNull { it.best }.maxOrNull() ?: 0).toString(), stringResource(R.string.streaks_longest_ever))
    }
}

@Composable
private fun StreakRow(r: StreakRecord, avatarUrl: String?, onClick: () -> Unit, onSave: () -> Unit) {
    ChannelRow(
        channelName(r), bestText(r), avatarUrl, onClick,
        modifier = Modifier.padding(horizontal = 12.dp),
        below = {
            r.status?.let { StreakChip(it.withoutCount(), onClick = null) }
            BestBar(r, Modifier.padding(top = 4.dp, end = 8.dp))
            // Not at the end of the row: the chip needs that room to say until when.
            if (r.status is StreakStatus.Missed) FilledTonalButton(onClick = onSave, Modifier.padding(top = 4.dp)) { Text(stringResource(R.string.streaks_save)) }
        },
        trailing = { r.count?.let { Count(it) } },
    )
}

/** The count stands next to it already. */
private fun StreakStatus.withoutCount(): StreakStatus = when (this) {
    is StreakStatus.Kept -> copy(count = null)
    is StreakStatus.Unconfirmed -> copy(count = null)
    is StreakStatus.AtRisk -> copy(count = null)
    is StreakStatus.Missed -> copy(count = null)
    is StreakStatus.Saving -> copy(count = null)
}

@Composable
private fun Count(count: Int) {
    Icon(Icons.Default.LocalFireDepartment, null, Modifier.size(20.dp), tint = Flame)
    Text(count.toString(), style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(start = 4.dp, end = 8.dp))
}

/** "Your longest yet", or how long the longest was. */
@Composable
private fun bestText(r: StreakRecord): String? {
    val best = r.best ?: return stringResource(R.string.streaks_none_yet)
    return if (best == r.count) stringResource(R.string.streaks_best_now) else pluralStringResource(R.plurals.streaks_best, best, best)
}

/** How far the streak is on the way to the longest one there. */
@Composable
private fun BestBar(r: StreakRecord, modifier: Modifier = Modifier) {
    val count = r.count ?: return
    val best = r.best ?: return
    Box(modifier.fillMaxWidth().height(4.dp).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceContainerHighest)) {
        Box(Modifier.fillMaxWidth((count.toFloat() / best).coerceIn(0.02f, 1f)).fillMaxHeight().clip(CircleShape).background(Flame))
    }
}

@OptIn(ExperimentalLayoutApi::class)
private fun LazyListScope.channelStreak(
    r: StreakRecord,
    isLive: Boolean,
    avatarUrl: String?,
    onSave: (StreakRecord) -> Unit,
    onOpen: (StreakRecord, live: Boolean) -> Unit,
) {
    item {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Avatar(avatarUrl, 56.dp)
                Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                    Text(channelName(r), style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    bestText(r)?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                }
                r.count?.let { Count(it) }
            }
            BestBar(r)
            r.status?.let { status ->
                // Only the time of day is told, so not that of an earlier stream's bonus.
                val keptAt = r.keptAtMillis?.takeIf { KnownStreak(null, 0L, it).keptRecently() }
                StreakChip(status.withoutCount(), onClick = null)
                // A missed one's chip says until when, and its button is right here.
                if (status !is StreakStatus.Missed) Text(streakExplanation(status, keptAt), style = MaterialTheme.typography.bodyMedium)
            }
            if (r.login != null) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (r.status is StreakStatus.Missed) Button(onClick = { onSave(r) }) { Text(stringResource(R.string.streaks_save)) }
                    if (isLive) FilledTonalButton(onClick = { onOpen(r, true) }) { Text(stringResource(R.string.streaks_watch)) }
                    else OutlinedButton(onClick = { onOpen(r, false) }) { Text(stringResource(R.string.streaks_open_channel)) }
                }
            }
        }
    }
    val counts = countsOverTime(r.events, CHART_BARS)
    if (counts.size >= 3) item { Chart(counts) }
    item { Heading(stringResource(R.string.streaks_tab_history)) }
    if (r.events.isEmpty()) item { QuietNote(stringResource(R.string.streaks_channel_empty)) }
    items(r.events.indices.reversed().toList(), key = { it }) { index ->
        val line = HistoryLine(r, index)
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            val (icon, tint) = eventIcon(line.text)
            Icon(icon, null, Modifier.size(20.dp), tint = tint)
            Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                Text(historyText(line), style = MaterialTheme.typography.bodyLarge)
                Text(AppDateTime.date(line.event.atMillis), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            EventEnd(line)
        }
    }
    item { Hint(stringResource(R.string.streaks_history_source)) }
}

private const val CHART_BARS = 30

/** The count, stream by stream. What it says is in the list below it too, so it isn't read out. */
@Composable
private fun Chart(counts: List<Int>) {
    val max = counts.max().coerceAtLeast(1)
    Row(
        Modifier.fillMaxWidth().height(80.dp).padding(horizontal = 16.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(3.dp),
        verticalAlignment = Alignment.Bottom,
    ) {
        counts.forEach { c ->
            Box(
                Modifier.weight(1f, fill = false).widthIn(max = 24.dp).fillMaxWidth().fillMaxHeight((c.toFloat() / max).coerceAtLeast(0.03f))
                    .clip(RoundedCornerShape(topStart = 3.dp, topEnd = 3.dp))
                    .background(if (c == 0) MaterialTheme.colorScheme.outlineVariant else Flame),
            )
        }
    }
}

/** When it happened, and the points it brought. */
@Composable
private fun EventEnd(line: HistoryLine) {
    Column(horizontalAlignment = Alignment.End) {
        Text(AppDateTime.time(LocalContext.current, line.event.atMillis), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        line.event.points?.let { points ->
            Text(
                pluralStringResource(R.plurals.streaks_points, points.toInt(), points),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.tertiary,
            )
        }
    }
    Spacer(Modifier.width(4.dp))
}

@Composable
private fun historyText(line: HistoryLine): String {
    val count = line.event.count
    return when (line.text) {
        HistoryText.Kept -> stringResource(R.string.streak_status_kept)
        HistoryText.Reached -> counted(R.plurals.streaks_event_reached, count)
        HistoryText.Started -> counted(R.plurals.streaks_event_started, count)
        HistoryText.Missed -> if (count == null) stringResource(R.string.streaks_event_missed_unknown) else counted(R.plurals.streaks_event_missed, count)
        HistoryText.Saved -> counted(R.plurals.streaks_event_saved, count)
        HistoryText.Ended -> counted(R.plurals.streaks_event_ended, count)
    }
}

@Composable
private fun counted(text: Int, count: Int?): String = (count ?: 0).let { pluralStringResource(text, it, it) }

@Composable
private fun eventIcon(text: HistoryText): Pair<ImageVector, Color> = when (text) {
    HistoryText.Reached, HistoryText.Started, HistoryText.Kept -> Icons.Default.LocalFireDepartment to Flame
    HistoryText.Saved -> Icons.Default.Restore to MaterialTheme.colorScheme.primary
    HistoryText.Missed -> Icons.Default.EventBusy to MaterialTheme.colorScheme.error
    HistoryText.Ended -> Icons.Default.HeartBroken to MaterialTheme.colorScheme.onSurfaceVariant
}
