package app.ultraviolet.ui.settings

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.HorizontalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.ultraviolet.R
import app.ultraviolet.background.screenScope
import app.ultraviolet.settings.PlaybackPrefs
import app.ultraviolet.streaks.AutoLurk
import app.ultraviolet.streaks.StreakChannel
import app.ultraviolet.streaks.StreakPrefs
import app.ultraviolet.streaks.WatchStreaks
import app.ultraviolet.ui.streaks.WatchStreaksDialog
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class WatchStreakViewModel @Inject constructor(private val streaks: WatchStreaks, private val autoLurk: AutoLurk) : ViewModel(screenScope()) {
    val prefs = streaks.prefs.stateIn(viewModelScope, SharingStarted.Eagerly, StreakPrefs())
    val lurkOn = autoLurk.prefs.map { it.enabled }.stateIn(viewModelScope, SharingStarted.Eagerly, false)
    fun exempt() = autoLurk.exempt()
    fun setShowOnFeed(on: Boolean) = viewModelScope.launch { streaks.setShowOnFeed(on) }
    fun setOfferLurk(on: Boolean) = viewModelScope.launch { streaks.setOfferLurk(on) }
    fun setNotifyKept(on: Boolean) = viewModelScope.launch { streaks.setNotifyKept(on) }
    fun setAutoSave(on: Boolean) = viewModelScope.launch { streaks.setAutoSave(on) }
    fun removeChannel(id: String, login: String) = viewModelScope.launch { streaks.setMarked(id, login, false) }
    fun removeLurkChannel(id: String, login: String) = viewModelScope.launch { streaks.setLurkListed(id, login, false) }
    fun setLurkPercent(id: String, percent: Int) = viewModelScope.launch { streaks.setLurkPercent(id, percent) }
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
            Hint(stringResource(R.string.minutes_watched_no_login), error = true)
        }
    }
}

@Composable
private fun WatchStreakSection(vm: WatchStreakViewModel = hiltViewModel()) {
    val streaks by vm.prefs.collectAsStateWithLifecycle()
    val lurkOn by vm.lurkOn.collectAsStateWithLifecycle()
    val exempt = rememberOnResume(vm::exempt)
    val setNotifyKept = rememberNotificationSwitch(vm::setNotifyKept)
    var showStreaks by rememberSaveable { mutableStateOf(false) }
    if (showStreaks) WatchStreaksDialog(onDismiss = { showStreaks = false })
    Column {
        Heading(stringResource(R.string.streaks_title))
        LinkRow(stringResource(R.string.streaks_open), stringResource(R.string.streaks_open_summary)) { showStreaks = true }
        SwitchRow(stringResource(R.string.settings_streak_feed), stringResource(R.string.settings_streak_feed_summary), streaks.showOnFeed, vm::setShowOnFeed)

        Label(stringResource(R.string.settings_streaks), stringResource(R.string.settings_streaks_summary))
        ChannelChips(streaks.channels, R.string.settings_streaks_none, R.string.settings_streak_remove, vm::removeChannel)
        SwitchRow(stringResource(R.string.settings_streak_lurk), stringResource(R.string.settings_streak_lurk_summary), streaks.offerLurk, vm::setOfferLurk)
        SwitchRow(stringResource(R.string.settings_streak_kept), stringResource(R.string.settings_streak_kept_summary), streaks.notifyKept, setNotifyKept)
        // Auto-lurk saves them whatever this says: it shows as on then, and the choice comes back once auto-lurk is off.
        SwitchRow(
            stringResource(R.string.settings_streak_auto_save), stringResource(R.string.settings_streak_auto_save_summary),
            streaks.autoSave || lurkOn, enabled = !lurkOn, onChange = vm::setAutoSave,
        )
        if (streaks.autoSave && !lurkOn && !exempt) {
            Hint(stringResource(R.string.settings_streak_auto_save_needs_exemption), error = true)
        }

        Heading(stringResource(R.string.settings_heading_lurking))
        AutoLurkSettings()
        Label(stringResource(R.string.settings_lurk_list), stringResource(R.string.settings_lurk_list_summary))
        LurkPriorityList(streaks, vm::setLurkPercent, vm::removeLurkChannel)
    }
}

/** A channel list as chips; tapping one takes it off ([remove], labelled by [removeLabel]). */
@Composable
private fun ChannelChips(channels: List<StreakChannel>, @StringRes none: Int, @StringRes removeLabel: Int, remove: (String, String) -> Unit) {
    if (channels.isEmpty()) Hint(stringResource(none))
    else RemovableChips(channels, { it.login }, removeLabel) { remove(it.id, it.login) }
}
