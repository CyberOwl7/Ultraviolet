package app.ultraviolet.ui.settings

import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.ultraviolet.R
import app.ultraviolet.background.screenScope
import app.ultraviolet.settings.AppDateTime
import app.ultraviolet.settings.DateOrder
import app.ultraviolet.settings.DateTimePrefs
import app.ultraviolet.settings.DateTimeSettings
import app.ultraviolet.settings.TimeFormat
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class DateTimeSettingsViewModel @Inject constructor(private val settings: DateTimeSettings) : ViewModel(screenScope()) {
    val prefs = settings.prefs.stateIn(viewModelScope, SharingStarted.Eagerly, DateTimePrefs())
    fun setTime(f: TimeFormat) = viewModelScope.launch { settings.setTime(f) }
    fun setDate(d: DateOrder) = viewModelScope.launch { settings.setDate(d) }
}

/** Settings › Appearance › Date and time: 12/24 hours and the date order, over the language's own. */
internal fun LazyListScope.dateTimeSettings() {
    item(key = "date-time") { DateTimeRows() }
}

@Composable
private fun DateTimeRows(vm: DateTimeSettingsViewModel = hiltViewModel()) {
    val p by vm.prefs.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val now = remember { System.currentTimeMillis() } // to show what the choice looks like
    Heading(stringResource(R.string.settings_heading_date_time))
    PickRow(
        stringResource(R.string.datetime_time), stringResource(R.string.datetime_time_summary), p.time,
        listOf(
            TimeFormat.System to stringResource(R.string.datetime_system),
            TimeFormat.H24 to stringResource(R.string.datetime_24h),
            TimeFormat.H12 to stringResource(R.string.datetime_12h),
        ),
    ) { vm.setTime(it) }
    PickRow(
        stringResource(R.string.datetime_date), stringResource(R.string.datetime_date_summary, AppDateTime.dayAndDate(context, now)), p.date,
        listOf(
            DateOrder.System to stringResource(R.string.datetime_system),
            DateOrder.Iso to "2026-11-28",
            DateOrder.DayMonthYear to "28/11/2026",
            DateOrder.MonthDayYear to "11/28/2026",
        ),
    ) { vm.setDate(it) }
}
