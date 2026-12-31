package app.ultraviolet.ui.settings

import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.res.stringResource
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.ultraviolet.R
import app.ultraviolet.background.screenScope
import app.ultraviolet.shouts.Shouts
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class ShoutsSettingsViewModel @Inject constructor(private val shouts: Shouts) : ViewModel(screenScope()) {
    val enabled = shouts.enabled.stateIn(viewModelScope, SharingStarted.Eagerly, true)

    private val turnedOn = MutableStateFlow(false)

    /**
     * Whether the switch shows: for accounts Twitch gave Shouts, and once turned off, as Twitch isn't asked then. It
     * stays when turned on again here: Twitch's answer takes a moment.
     */
    val visible = combine(shouts.enabled, shouts.access, turnedOn) { on, access, here -> !on || here || Shouts.shown(access) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, false)

    fun set(on: Boolean) {
        turnedOn.value = on
        viewModelScope.launch { shouts.setEnabled(on) }
    }
}

/** Settings › Chat: Streamer Shouts on or off (shouts/Shouts.kt). */
internal fun LazyListScope.shoutsSettings() {
    item(key = "shouts") { ShoutsRow() }
}

@Composable
private fun ShoutsRow(vm: ShoutsSettingsViewModel = hiltViewModel()) {
    val on by vm.enabled.collectAsStateWithLifecycle()
    SwitchRow(stringResource(R.string.shouts_setting), stringResource(R.string.shouts_setting_summary), on) { vm.set(it) }
}
