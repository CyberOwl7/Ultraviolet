package app.ultraviolet.ui.stats

import android.content.Intent
import android.content.res.Resources
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BarChart
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.ultraviolet.R
import app.ultraviolet.stats.WatchLog
import app.ultraviolet.stats.WatchSummary
import app.ultraviolet.stats.WatchTime
import app.ultraviolet.ui.common.AppMenuItem
import app.ultraviolet.ui.common.EmptyState
import app.ultraviolet.ui.common.FullScreenDialog
import app.ultraviolet.ui.nav.LocalAppActions
import app.ultraviolet.ui.settings.ChipChoices
import app.ultraviolet.ui.settings.Heading
import app.ultraviolet.ui.settings.SwitchRow
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.launch
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.format.TextStyle
import java.util.Locale
import javax.inject.Inject

@HiltViewModel
class WatchStatsViewModel @Inject constructor(val watchTime: WatchTime) : ViewModel() {
    fun setEnabled(on: Boolean) = viewModelScope.launch { watchTime.setEnabled(on) }
    fun clear() = viewModelScope.launch { watchTime.clear() }
}

/** The ranges the stats screen offers. */
enum class StatsRange(val label: Int) { Week(R.string.stats_range_week), Month(R.string.stats_range_month), Year(R.string.stats_range_year), All(R.string.stats_range_all) }

internal fun StatsRange.from(today: LocalDate, log: WatchLog): LocalDate = when (this) {
    StatsRange.Week -> today.minusDays(6)
    StatsRange.Month -> today.minusDays(29)
    StatsRange.Year -> today.withDayOfYear(1)
    StatsRange.All -> log.days.keys.mapNotNull { WatchLog.parse(it) }.minOrNull() ?: today
}

/** "3 h 20 min", "45 min", "0 min". */
internal fun hoursText(seconds: Long): String {
    val minutes = seconds / 60
    val h = minutes / 60
    val m = minutes % 60
    return when {
        h == 0L -> "$m min"
        m == 0L -> "$h h"
        else -> "$h h $m min"
    }
}

/** Home menu entry. */
@Composable
fun WatchStatsMenuItem(close: () -> Unit, onOpen: () -> Unit) {
    AppMenuItem(
        text = { Text(stringResource(R.string.stats_title)) },
        leadingIcon = { Icon(Icons.Default.BarChart, null) },
        onClick = { close(); onOpen() },
    )
}

/** Watch time: totals, top channels and categories, days of the week, a recap to share; the switch and Clear. */
@Composable
fun WatchStatsDialog(onDismiss: () -> Unit, vm: WatchStatsViewModel = hiltViewModel()) {
    val log by vm.watchTime.log.collectAsStateWithLifecycle()
    val enabled by vm.watchTime.enabled.collectAsStateWithLifecycle()
    var range by rememberSaveable { mutableStateOf(StatsRange.Week) }
    var confirmClear by remember { mutableStateOf(false) }
    val actions = LocalAppActions.current
    val context = LocalContext.current
    val resources = LocalResources.current
    val today = LocalDate.now()
    val summary = remember(log, range, today) {
        log?.let { WatchSummary.of(it, range.from(today, it), today) }
    }
    val recapTitle = stringResource(R.string.stats_recap_title, stringResource(range.label))
    FullScreenDialog(
        stringResource(R.string.stats_title),
        onDismiss,
        actions = {
            if (summary != null && summary.totalSeconds > 0) {
                IconButton(onClick = {
                    val text = recapText(resources, recapTitle, summary)
                    context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text), null))
                }) { Icon(Icons.Default.Share, stringResource(R.string.stats_share)) }
            }
        },
    ) {
        ChipChoices(StatsRange.entries, range, { range = it }) { stringResource(it.label) }
        LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            if (summary == null || summary.totalSeconds == 0L) {
                item {
                    EmptyState(Icons.Default.BarChart, null, stringResource(if (enabled) R.string.stats_empty else R.string.stats_off))
                }
            } else {
                item {
                    Row(Modifier.fillMaxWidth().padding(16.dp)) {
                        Big(hoursText(summary.totalSeconds), stringResource(R.string.stats_watched))
                        Big(summary.daysWatched.toString(), pluralStringResource(R.plurals.stats_days, summary.daysWatched))
                        Big(summary.longestRun.toString(), pluralStringResource(R.plurals.stats_run, summary.longestRun))
                    }
                }
                item { Heading(stringResource(R.string.stats_weekdays)) }
                item { Weekdays(summary.byWeekday) }
                item { Heading(stringResource(R.string.stats_top_channels)) }
                val maxChannel = summary.channels.firstOrNull()?.seconds ?: 1
                items(summary.channels.take(10), key = { "c:" + it.login }) { c ->
                    BarRow(c.name, hoursText(c.seconds), c.seconds.toFloat() / maxChannel) { onDismiss(); actions.openProfile(c.login) }
                }
                if (summary.categories.isNotEmpty()) {
                    item { Heading(stringResource(R.string.stats_top_categories)) }
                    val maxCategory = summary.categories.first().seconds
                    items(summary.categories.take(5), key = { "g:" + it.id }) { g ->
                        BarRow(g.name.ifBlank { g.id }, hoursText(g.seconds), g.seconds.toFloat() / maxCategory) { onDismiss(); actions.openCategory(g.id, g.name) }
                    }
                }
            }
            item {
                SwitchRow(stringResource(R.string.stats_keep), stringResource(R.string.stats_keep_summary), enabled) { vm.setEnabled(it) }
            }
            item {
                TextButton(onClick = { confirmClear = true }, modifier = Modifier.padding(horizontal = 4.dp)) { Text(stringResource(R.string.stats_clear)) }
            }
        }
    }
    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text(stringResource(R.string.stats_clear)) },
            text = { Text(stringResource(R.string.stats_clear_text)) },
            confirmButton = { TextButton(onClick = { confirmClear = false; vm.clear() }) { Text(stringResource(R.string.stats_clear_confirm)) } },
            dismissButton = { TextButton(onClick = { confirmClear = false }) { Text(stringResource(android.R.string.cancel)) } },
        )
    }
}

private fun recapText(res: Resources, title: String, s: WatchSummary): String = buildString {
    appendLine(title)
    appendLine(res.getQuantityString(R.plurals.stats_recap_watched, s.daysWatched, hoursText(s.totalSeconds), s.daysWatched))
    appendLine(res.getQuantityString(R.plurals.stats_recap_run, s.longestRun, s.longestRun))
    if (s.channels.isNotEmpty()) {
        appendLine()
        appendLine(res.getString(R.string.stats_recap_channels))
        s.channels.take(5).forEachIndexed { i, c -> appendLine("${i + 1}. ${c.name} · ${hoursText(c.seconds)}") }
    }
    if (s.categories.isNotEmpty()) {
        appendLine()
        appendLine(res.getString(R.string.stats_recap_categories, s.categories.take(3).joinToString { it.name }))
    }
    appendLine()
    append("#Ultraviolet")
}

@Composable
private fun RowScope.Big(value: String, label: String) {
    Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(value, style = MaterialTheme.typography.headlineSmall)
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
    }
}

@Composable
private fun BarRow(name: String, value: String, fraction: Float, onClick: () -> Unit) {
    Column(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(name, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            Text(value, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Spacer(Modifier.height(4.dp))
        Box(Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)).background(MaterialTheme.colorScheme.surfaceContainerHighest)) {
            Box(Modifier.fillMaxWidth(fraction.coerceIn(0.02f, 1f)).fillMaxHeight().clip(RoundedCornerShape(3.dp)).background(MaterialTheme.colorScheme.primary))
        }
    }
}

@Composable
private fun Weekdays(seconds: List<Long>) {
    val max = (seconds.maxOrNull() ?: 0L).coerceAtLeast(1L)
    Row(Modifier.fillMaxWidth().height(110.dp).padding(horizontal = 16.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.Bottom) {
        seconds.forEachIndexed { i, s ->
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Bottom, modifier = Modifier.fillMaxHeight()) {
                Box(Modifier.width(22.dp).weight(1f, fill = true), contentAlignment = Alignment.BottomCenter) {
                    Box(
                        Modifier.fillMaxWidth().fillMaxHeight((s.toFloat() / max).coerceIn(0.02f, 1f))
                            .clip(RoundedCornerShape(topStart = 4.dp, topEnd = 4.dp))
                            .background(MaterialTheme.colorScheme.primary),
                    )
                }
                Text(DayOfWeek.of(i + 1).getDisplayName(TextStyle.NARROW, Locale.getDefault()), style = MaterialTheme.typography.labelSmall)
            }
        }
    }
}
