package app.ultraviolet.ui.settings

import android.text.format.Formatter
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Modifier
import androidx.compose.runtime.getValue
import androidx.compose.ui.res.stringResource
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.ultraviolet.R
import app.ultraviolet.settings.CapAction
import app.ultraviolet.settings.DataSaverDecision
import app.ultraviolet.settings.DataSaverPrefs
import app.ultraviolet.settings.DataSaverSettings
import app.ultraviolet.settings.DataUsage
import app.ultraviolet.settings.MeteredAction
import dagger.hilt.android.lifecycle.HiltViewModel
import java.time.LocalDate
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class DataSaverViewModel @Inject constructor(
    private val settings: DataSaverSettings,
    val usage: DataUsage,
) : ViewModel() {
    val prefs = settings.prefs.stateIn(viewModelScope, SharingStarted.Eagerly, DataSaverPrefs())
    fun setDailyCapMb(mb: Int) = viewModelScope.launch { settings.setDailyCapMb(mb) }
    fun setCapAction(a: CapAction) = viewModelScope.launch { settings.setCapAction(a) }
    fun setAction(a: MeteredAction) = viewModelScope.launch { settings.setAction(a) }
    fun setMaxVideoKbps(kbps: Int) = viewModelScope.launch { settings.setMaxVideoKbps(kbps) }
    fun setResumeUnmetered(on: Boolean) = viewModelScope.launch { settings.setResumeUnmetered(on) }
}

/** Settings › Data saver: on mobile data or another metered connection, cap the video, stop streams or cut everything. */
internal fun LazyListScope.dataSaverSettings() {
    item { DataSaverSection() }
}

@Composable
private fun DataSaverSection(vm: DataSaverViewModel = hiltViewModel()) {
    val prefs by vm.prefs.collectAsStateWithLifecycle()
    Column {
        ChoiceRow(R.string.data_saver_action, prefs.action, MeteredAction.entries, ::meteredLabel, vm::setAction, R.string.data_saver_action_summary)
        if (prefs.action == MeteredAction.LimitBandwidth) {
            KbpsRow(prefs.maxVideoKbps, vm::setMaxVideoKbps)
        }
        if (prefs.action == MeteredAction.StopStreams || prefs.action == MeteredAction.CutConnection) {
            SwitchRow(stringResource(R.string.data_saver_resume), stringResource(R.string.data_saver_resume_summary), prefs.resumeUnmetered, vm::setResumeUnmetered)
        }
        if (prefs.action == MeteredAction.CutConnection) Hint(stringResource(R.string.data_saver_cut_summary))
        DataUsageRows(vm, prefs)
    }
}

/** What the app used today and this month, and the daily mobile data limit. */
@Composable
private fun DataUsageRows(vm: DataSaverViewModel, prefs: DataSaverPrefs) {
    val context = LocalContext.current
    val today by vm.usage.today.collectAsStateWithLifecycle()
    val log by vm.usage.log.collectAsStateWithLifecycle()
    val month = remember(log) { log.since(LocalDate.now().withDayOfMonth(1)) }
    fun size(bytes: Long) = Formatter.formatShortFileSize(context, bytes)
    Heading(stringResource(R.string.data_usage_title))
    Hint(stringResource(R.string.data_usage_today, size(today.mobileBytes), size(today.wifiBytes)))
    Hint(stringResource(R.string.data_usage_month, size(month.mobileBytes), size(month.wifiBytes)))
    if (prefs.dailyCapMb > 0) {
        val cap = prefs.dailyCapMb * 1_000_000L
        LinearProgressIndicator(
            progress = { (today.mobileBytes.toFloat() / cap).coerceIn(0f, 1f) },
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
        )
    }
    ChoiceMenuRow(
        R.string.data_cap_title,
        prefs.dailyCapMb,
        DataSaverDecision.CAP_CHOICES.let { if (prefs.dailyCapMb in it) it else (it + prefs.dailyCapMb).sorted() },
        { if (it == 0) stringResource(R.string.data_cap_none) else size(it * 1_000_000L) },
        vm::setDailyCapMb,
        R.string.data_cap_summary,
    )
    if (prefs.dailyCapMb > 0) {
        ChoiceRow(R.string.data_cap_action, prefs.capAction, CapAction.entries, ::capLabel, vm::setCapAction)
    }
    TextButton(onClick = { vm.usage.clear() }, modifier = Modifier.padding(horizontal = 8.dp)) { Text(stringResource(R.string.data_usage_reset)) }
}

@StringRes
private fun capLabel(a: CapAction): Int = when (a) {
    CapAction.LowestQuality -> R.string.data_cap_lowest
    CapAction.AudioOnly -> R.string.data_cap_audio
    CapAction.StopStreams -> R.string.data_cap_stop
}

@Composable
private fun KbpsRow(current: Int, onChoose: (Int) -> Unit) =
    ChoiceMenuRow(
        R.string.data_saver_limit,
        current,
        DataSaverDecision.KBPS_CHOICES.let { if (current in it) it else (it + current).sorted() },
        { kbpsLabel(it) },
        onChoose,
        R.string.data_saver_limit_summary,
    )

/** "1.5 Mbit/s (≈ 0.7 GB an hour)": the cap and what an hour at it costs at most. */
@Composable
private fun kbpsLabel(kbps: Int): String {
    val rate = if (kbps >= 1_000) stringResource(R.string.data_saver_mbps, kbps / 1_000f) else stringResource(R.string.data_saver_kbps, kbps)
    return stringResource(R.string.data_saver_per_hour, rate, kbps * 3_600 / 8 / 1_000_000f)
}

@StringRes
private fun meteredLabel(a: MeteredAction): Int = when (a) {
    MeteredAction.Off -> R.string.data_saver_off
    MeteredAction.LimitBandwidth -> R.string.data_saver_limit_action
    MeteredAction.StopStreams -> R.string.data_saver_stop
    MeteredAction.CutConnection -> R.string.data_saver_cut
}
