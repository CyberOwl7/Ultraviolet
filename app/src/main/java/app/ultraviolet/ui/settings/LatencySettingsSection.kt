package app.ultraviolet.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.res.stringResource
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.ultraviolet.R
import app.ultraviolet.background.screenScope
import app.ultraviolet.settings.LatencyPrefs
import app.ultraviolet.settings.LatencySettings
import app.ultraviolet.twitch.playback.LatencyFloor
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class LatencySettingsViewModel @Inject constructor(private val settings: LatencySettings) : ViewModel(screenScope()) {
    val prefs = settings.prefs.stateIn(viewModelScope, SharingStarted.Eagerly, LatencyPrefs())
    fun setAdapt(on: Boolean) = viewModelScope.launch { settings.setAdapt(on) }
    fun setFloor(floor: LatencyFloor) = viewModelScope.launch { settings.setFloor(floor) }
}

/** Settings › Playback: whether the latency target adapts to the connection, and the lowest one allowed. */
@Composable
internal fun LatencySettingsRows(vm: LatencySettingsViewModel = hiltViewModel()) {
    val prefs by vm.prefs.collectAsStateWithLifecycle()
    Column {
        SwitchRow(stringResource(R.string.latency_adapt), stringResource(R.string.latency_adapt_summary), prefs.adapt, vm::setAdapt)
        ChoiceRow(R.string.latency_floor, prefs.floor, LatencyFloor.entries, ::floorLabel, vm::setFloor, R.string.latency_floor_summary)
    }
}

private fun floorLabel(floor: LatencyFloor): Int = when (floor) {
    LatencyFloor.Auto -> R.string.latency_floor_auto
    LatencyFloor.OneSecond -> R.string.latency_floor_1
    LatencyFloor.TwoSeconds -> R.string.latency_floor_2
    LatencyFloor.ThreeSeconds -> R.string.latency_floor_3
}
