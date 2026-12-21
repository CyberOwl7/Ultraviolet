package app.ultraviolet.ui.settings

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.runtime.Composable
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
import app.ultraviolet.settings.DataSaverDecision
import app.ultraviolet.settings.DataSaverPrefs
import app.ultraviolet.settings.DataSaverSettings
import app.ultraviolet.settings.MeteredAction
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class DataSaverViewModel @Inject constructor(
    private val settings: DataSaverSettings,
    val usage: app.ultraviolet.settings.DataUsage,
) : ViewModel() {
    val prefs = settings.prefs.stateIn(viewModelScope, SharingStarted.Eagerly, DataSaverPrefs())
    fun setDailyCapMb(mb: Int) = viewModelScope.launch { settings.setDailyCapMb(mb) }
    fun setCapAction(a: app.ultraviolet.settings.CapAction) = viewModelScope.launch { settings.setCapAction(a) }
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
        ChoiceRow(R.string.data_saver_action, prefs.action, MeteredAction.entries, ::meteredLabel, vm::setAction)
        Hint(R.string.data_saver_action_summary)
        if (prefs.action == MeteredAction.LimitBandwidth) {
            KbpsRow(prefs.maxVideoKbps, vm::setMaxVideoKbps)
            Hint(R.string.data_saver_limit_summary)
        }
        if (prefs.action == MeteredAction.StopStreams || prefs.action == MeteredAction.CutConnection) {
            SwitchRow(stringResource(R.string.data_saver_resume), stringResource(R.string.data_saver_resume_summary), prefs.resumeUnmetered, vm::setResumeUnmetered)
        }
        if (prefs.action == MeteredAction.CutConnection) Hint(R.string.data_saver_cut_summary)
        DataUsageRows(vm, prefs)
    }
}

/** What the app used today and this month, and the daily mobile data limit. */
@Composable
private fun DataUsageRows(vm: DataSaverViewModel, prefs: DataSaverPrefs) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val today by vm.usage.today.collectAsStateWithLifecycle()
    val log by vm.usage.log.collectAsStateWithLifecycle()
    val month = androidx.compose.runtime.remember(log) { log.since(java.time.LocalDate.now().withDayOfMonth(1)) }
    fun size(bytes: Long) = android.text.format.Formatter.formatShortFileSize(context, bytes)
    androidx.compose.material3.HorizontalDivider(Modifier.padding(vertical = 8.dp))
    androidx.compose.material3.Text(
        stringResource(R.string.data_usage_title),
        style = androidx.compose.material3.MaterialTheme.typography.titleSmall,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
    )
    Hint(stringResource(R.string.data_usage_today, size(today.mobileBytes), size(today.wifiBytes)))
    Hint(stringResource(R.string.data_usage_month, size(month.mobileBytes), size(month.wifiBytes)))
    if (prefs.dailyCapMb > 0) {
        val cap = prefs.dailyCapMb * 1_000_000L
        androidx.compose.material3.LinearProgressIndicator(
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
    )
    if (prefs.dailyCapMb > 0) {
        ChoiceRow(R.string.data_cap_action, prefs.capAction, app.ultraviolet.settings.CapAction.entries, ::capLabel, vm::setCapAction)
    }
    Hint(R.string.data_cap_summary)
    androidx.compose.material3.TextButton(onClick = { vm.usage.clear() }, modifier = Modifier.padding(horizontal = 8.dp)) {
        androidx.compose.material3.Text(stringResource(R.string.data_usage_reset))
    }
}

@StringRes
private fun capLabel(a: app.ultraviolet.settings.CapAction): Int = when (a) {
    app.ultraviolet.settings.CapAction.LowestQuality -> R.string.data_cap_lowest
    app.ultraviolet.settings.CapAction.AudioOnly -> R.string.data_cap_audio
    app.ultraviolet.settings.CapAction.StopStreams -> R.string.data_cap_stop
}

@Composable
private fun KbpsRow(current: Int, onChoose: (Int) -> Unit) =
    ChoiceMenuRow(
        R.string.data_saver_limit,
        current,
        DataSaverDecision.KBPS_CHOICES.let { if (current in it) it else (it + current).sorted() },
        { kbpsLabel(it) },
        onChoose,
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
