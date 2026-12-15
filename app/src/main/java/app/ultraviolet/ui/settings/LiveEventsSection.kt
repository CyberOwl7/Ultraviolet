package app.ultraviolet.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.ultraviolet.R
import app.ultraviolet.live.LiveEventsPrefs
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class LiveEventsSettingsViewModel @Inject constructor(private val prefs: LiveEventsPrefs) : ViewModel() {
    val enabled = prefs.enabled.stateIn(viewModelScope, SharingStarted.Eagerly, true)
    fun setEnabled(on: Boolean) = viewModelScope.launch { prefs.setEnabled(on) }
}

/** Settings › Live events (7TV's live emote updates follow the 7TV switch instead). */
internal fun LazyListScope.liveEventsSettings() {
    item { LiveEventsSection() }
}

@Composable
private fun LiveEventsSection(vm: LiveEventsSettingsViewModel = hiltViewModel()) {
    val enabled by vm.enabled.collectAsStateWithLifecycle()
    Column {
        Text(
            stringResource(R.string.settings_live_events),
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
        )
        SwitchRow(stringResource(R.string.settings_live_hermes), stringResource(R.string.settings_live_hermes_summary), enabled) { vm.setEnabled(it) }
        if (enabled) app.ultraviolet.ui.live.FollowRaidsSetting()
    }
}
