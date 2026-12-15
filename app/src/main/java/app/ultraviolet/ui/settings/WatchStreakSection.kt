package app.ultraviolet.ui.settings

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.InputChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.ultraviolet.R
import app.ultraviolet.settings.PlaybackPrefs
import app.ultraviolet.streaks.AutoLurk
import app.ultraviolet.streaks.StreakChannel
import app.ultraviolet.streaks.StreakPrefs
import app.ultraviolet.streaks.WatchStreaks
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class WatchStreakViewModel @Inject constructor(private val streaks: WatchStreaks, private val autoLurk: AutoLurk) : ViewModel() {
    val prefs = streaks.prefs.stateIn(viewModelScope, SharingStarted.Eagerly, StreakPrefs())
    fun exempt() = autoLurk.exempt()
    fun setShowOnFeed(on: Boolean) = viewModelScope.launch { streaks.setShowOnFeed(on) }
    fun setOfferLurk(on: Boolean) = viewModelScope.launch { streaks.setOfferLurk(on) }
    fun setNotifyKept(on: Boolean) = viewModelScope.launch { streaks.setNotifyKept(on) }
    fun setAutoSave(on: Boolean) = viewModelScope.launch { streaks.setAutoSave(on) }
    fun removeChannel(id: String, login: String) = viewModelScope.launch { streaks.setMarked(id, login, false) }
    fun removeLurkChannel(id: String, login: String) = viewModelScope.launch { streaks.setLurkListed(id, login, false) }
}

/**
 * Settings › Watch streak: everything about watch streaks in one place — the Following page's streak status,
 * reminders and the channels picked for them, the "kept" notification, saving missed streaks, auto-lurk and the
 * minutes-watched experiment.
 */
internal fun LazyListScope.watchStreakSettings(playback: PlaybackPrefs, vm: SettingsViewModel, webLogin: String?) {
    item { WatchStreakSection() }
    item { HorizontalDivider(Modifier.padding(vertical = 8.dp)) }
    item {
        SwitchRow(stringResource(R.string.minutes_watched), stringResource(R.string.minutes_watched_summary), playback.reportMinutesWatched, vm::setReportMinutesWatched)
    }
    if (playback.reportMinutesWatched && webLogin == null) {
        item {
            Text(
                stringResource(R.string.minutes_watched_no_login),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.padding(horizontal = 16.dp),
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun WatchStreakSection(vm: WatchStreakViewModel = hiltViewModel()) {
    val streaks by vm.prefs.collectAsStateWithLifecycle()
    // Granted in Android's dialog or settings: looked at again on coming back (as AutoLurkSettings does).
    var exempt by remember { mutableStateOf(vm.exempt()) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { exempt = vm.exempt() }
    val askNotifyKept = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.RequestPermission(),
    ) { granted -> vm.setNotifyKept(granted) }
    Column {
        SwitchRow(stringResource(R.string.settings_streak_feed), stringResource(R.string.settings_streak_feed_summary), streaks.showOnFeed, vm::setShowOnFeed)

        Label(stringResource(R.string.settings_streaks), stringResource(R.string.settings_streaks_summary))
        ChannelChips(streaks.channels, R.string.settings_streaks_none, R.string.settings_streak_remove, vm::removeChannel)
        SwitchRow(stringResource(R.string.settings_streak_lurk), stringResource(R.string.settings_streak_lurk_summary), streaks.offerLurk, vm::setOfferLurk)
        SwitchRow(stringResource(R.string.settings_streak_kept), stringResource(R.string.settings_streak_kept_summary), streaks.notifyKept) { on ->
            if (on && android.os.Build.VERSION.SDK_INT >= 33) askNotifyKept.launch(android.Manifest.permission.POST_NOTIFICATIONS)
            else vm.setNotifyKept(on)
        }
        SwitchRow(stringResource(R.string.settings_streak_auto_save), stringResource(R.string.settings_streak_auto_save_summary), streaks.autoSave, vm::setAutoSave)
        if (streaks.autoSave && !exempt) {
            Text(
                stringResource(R.string.settings_streak_auto_save_needs_exemption),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.padding(horizontal = 16.dp),
            )
        }
        AutoLurkSettings()
        Label(stringResource(R.string.settings_lurk_list), stringResource(R.string.settings_lurk_list_summary))
        ChannelChips(streaks.lurkChannels, R.string.settings_lurk_list_none, R.string.settings_lurk_list_remove, vm::removeLurkChannel)
    }
}

/** A channel list as chips; tapping one takes it off ([remove], labelled by [removeLabel]). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ChannelChips(channels: List<StreakChannel>, @StringRes none: Int, @StringRes removeLabel: Int, remove: (String, String) -> Unit) {
    if (channels.isEmpty()) {
        Text(stringResource(none), style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(horizontal = 16.dp))
        return
    }
    FlowRow(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        channels.forEach { c ->
            InputChip(
                selected = false,
                onClick = { remove(c.id, c.login) },
                label = { Text(c.login) },
                trailingIcon = { Icon(Icons.Default.Close, stringResource(removeLabel, c.login), Modifier.size(16.dp)) },
            )
        }
    }
}
