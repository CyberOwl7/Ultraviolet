package app.ultraviolet.ui.events

import app.ultraviolet.background.screenScope
import app.ultraviolet.settings.FoldStart
import app.ultraviolet.settings.PanelFolds
import app.ultraviolet.ui.settings.ChoiceRow
import app.ultraviolet.ui.settings.foldStartName
import kotlinx.coroutines.flow.map
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.res.stringResource
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.ultraviolet.R
import app.ultraviolet.events.EventPrefs
import app.ultraviolet.ui.settings.SwitchRow
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class EventSettingsViewModel @Inject constructor(private val prefs: EventPrefs, private val folds: PanelFolds) : ViewModel(screenScope()) {
    val shown = prefs.shown.stateIn(viewModelScope, SharingStarted.Eagerly, EventPrefs.Kind.entries.toSet())
    fun set(kind: EventPrefs.Kind, on: Boolean) = viewModelScope.launch { prefs.set(kind, on) }
    val start = folds.stored.map { it?.bars ?: FoldStart.AsLeft }.stateIn(viewModelScope, SharingStarted.Eagerly, FoldStart.AsLeft)
    fun setStart(start: FoldStart) = viewModelScope.launch { folds.setBars(start) }
}

/** Settings › Live events: which bars show over the chat ([EventStrip]), and extensions. */
@Composable
fun EventSettings(vm: EventSettingsViewModel = hiltViewModel()) {
    val shown by vm.shown.collectAsStateWithLifecycle()
    val start by vm.start.collectAsStateWithLifecycle()
    ChoiceRow(R.string.settings_bars_start, start, FoldStart.entries, ::foldStartName, vm::setStart, summary = R.string.settings_bars_start_summary)
    EventPrefs.Kind.entries.forEach { kind ->
        val (title, summary) = textsOf(kind)
        SwitchRow(stringResource(title), stringResource(summary), kind in shown) { vm.set(kind, it) }
    }
}

private data class Texts(@StringRes val title: Int, @StringRes val summary: Int)

private fun textsOf(kind: EventPrefs.Kind): Texts = when (kind) {
    EventPrefs.Kind.Events -> Texts(R.string.settings_events, R.string.settings_events_summary)
    EventPrefs.Kind.Trains -> Texts(R.string.settings_event_trains, R.string.settings_event_trains_summary)
    EventPrefs.Kind.Polls -> Texts(R.string.settings_event_polls, R.string.settings_event_polls_summary)
    EventPrefs.Kind.Pins -> Texts(R.string.settings_event_pins, R.string.settings_event_pins_summary)
    EventPrefs.Kind.Leaderboards -> Texts(R.string.settings_event_boards, R.string.settings_event_boards_summary)
    EventPrefs.Kind.Goals -> Texts(R.string.settings_event_goals, R.string.settings_event_goals_summary)
    EventPrefs.Kind.Sponsors -> Texts(R.string.settings_event_sponsors, R.string.settings_event_sponsors_summary)
    EventPrefs.Kind.Extensions -> Texts(R.string.settings_extensions, R.string.settings_extensions_summary)
}
