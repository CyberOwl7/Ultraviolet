package app.ultraviolet.ui.settings

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.runtime.Composable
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
class DataSaverViewModel @Inject constructor(private val settings: DataSaverSettings) : ViewModel() {
    val prefs = settings.prefs.stateIn(viewModelScope, SharingStarted.Eagerly, DataSaverPrefs())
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
    }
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
