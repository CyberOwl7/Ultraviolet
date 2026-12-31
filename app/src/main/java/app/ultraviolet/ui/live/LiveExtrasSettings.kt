package app.ultraviolet.ui.live

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.res.stringResource
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.ultraviolet.R
import app.ultraviolet.background.screenScope
import app.ultraviolet.live.LiveExtrasPrefs
import app.ultraviolet.ui.settings.SwitchRow
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class LiveExtrasSettingsViewModel @Inject constructor(private val prefs: LiveExtrasPrefs) : ViewModel(screenScope()) {
    val followRaids = prefs.followRaids.stateIn(viewModelScope, SharingStarted.Eagerly, true)
    val clipPreviews = prefs.clipPreviews.stateIn(viewModelScope, SharingStarted.Eagerly, true)
    fun setFollowRaids(on: Boolean) = viewModelScope.launch { prefs.setFollowRaids(on) }
    fun setClipPreviews(on: Boolean) = viewModelScope.launch { prefs.setClipPreviews(on) }
}

/** Settings › Live events: follow raids. */
@Composable
fun FollowRaidsSetting(vm: LiveExtrasSettingsViewModel = hiltViewModel()) {
    val on by vm.followRaids.collectAsStateWithLifecycle()
    SwitchRow(stringResource(R.string.settings_follow_raids), stringResource(R.string.settings_follow_raids_summary), on) { vm.setFollowRaids(it) }
}

/** Settings › Chat: clip previews. */
@Composable
fun ClipPreviewSetting(vm: LiveExtrasSettingsViewModel = hiltViewModel()) {
    val on by vm.clipPreviews.collectAsStateWithLifecycle()
    SwitchRow(stringResource(R.string.settings_clip_previews), stringResource(R.string.settings_clip_previews_summary), on) { vm.setClipPreviews(it) }
}
