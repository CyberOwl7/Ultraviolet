package app.ultraviolet.ui.settings

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.NotificationsOff
import androidx.compose.material.icons.filled.TaskAlt
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimeInput
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.ultraviolet.R
import app.ultraviolet.background.screenScope
import app.ultraviolet.notify.LiveCheckWorker
import app.ultraviolet.notify.NotificationPrefs
import app.ultraviolet.notify.NotifyPrefs
import app.ultraviolet.notify.QuietHours
import app.ultraviolet.notify.QuietMode
import app.ultraviolet.settings.SettingsStore
import app.ultraviolet.ui.common.ValueSlider
import app.ultraviolet.ui.home.AvatarCorner
import app.ultraviolet.ui.home.HomePrefs
import app.ultraviolet.ui.home.SwipeZones
import androidx.compose.runtime.mutableFloatStateOf
import app.ultraviolet.ui.common.ChipChoices
import kotlin.math.roundToInt
import app.ultraviolet.ui.nav.LocalAppActions
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

/** Settings sections of the start screen, go-live timing and debug (each placed in SettingsScreen with one line). */
@HiltViewModel
class NavSettingsViewModel @Inject constructor(
    private val notifications: NotificationPrefs,
    private val settings: SettingsStore,
    private val home: HomePrefs,
    @ApplicationContext private val context: Context,
    private val mutedChannels: app.ultraviolet.channels.MutedChannels,
) : ViewModel(screenScope()) {
    /** Channels muted with "Mute" (hidden from feeds and notifications): id -> login. */
    val hidden = mutedChannels.muted.stateIn(viewModelScope, SharingStarted.Eagerly, emptyMap())
    fun unhide(id: String, login: String) = viewModelScope.launch { mutedChannels.setMuted(id, login, false) }
    val notify = notifications.prefs.stateIn(viewModelScope, SharingStarted.Eagerly, NotifyPrefs())
    val navBarAtTop = home.navBarAtTop.stateIn(viewModelScope, SharingStarted.Eagerly, false)
    val navBarLabels = home.navBarLabels.stateIn(viewModelScope, SharingStarted.Eagerly, false)
    val avatarCorner = home.avatarCorner.stateIn(viewModelScope, SharingStarted.Eagerly, AvatarCorner.BottomStart)
    val swipeZones = home.swipeZones.stateIn(viewModelScope, SharingStarted.Eagerly, SwipeZones())
    val modTabAnyTime = home.modTabAnyTime.stateIn(viewModelScope, SharingStarted.Eagerly, false)

    fun setInterval(minutes: Int) = viewModelScope.launch {
        notifications.setInterval(minutes)
        if (settings.goLiveNotifications.first()) LiveCheckWorker.schedule(context, true, minutes)
    }

    fun setQuietMode(mode: QuietMode) = viewModelScope.launch { notifications.setQuietMode(mode) }
    fun setQuietStart(minute: Int) = viewModelScope.launch { notifications.setQuietStart(minute) }
    fun setQuietEnd(minute: Int) = viewModelScope.launch { notifications.setQuietEnd(minute) }
    fun unmute(id: String, login: String) = viewModelScope.launch { notifications.setMuted(id, login, false) }
    fun setNavBarAtTop(top: Boolean) = viewModelScope.launch { home.setNavBarAtTop(top) }
    fun setNavBarLabels(on: Boolean) = viewModelScope.launch { home.setNavBarLabels(on) }
    fun setAvatarCorner(corner: AvatarCorner) = viewModelScope.launch { home.setAvatarCorner(corner) }
    fun setSwipeSplit(split: Float) = viewModelScope.launch { home.setSwipeSplit(split) }
    fun setSwipeInverted(inverted: Boolean) = viewModelScope.launch { home.setSwipeInverted(inverted) }
    fun setModTabAnyTime(on: Boolean) = viewModelScope.launch { home.setModTabAnyTime(on) }
}

/** Go-live notification timing, under the go-live switch: interval, quiet hours, muted channels. */
internal fun LazyListScope.notificationTimerSettings() {
    item(key = "notify-interval") {
        val vm: NavSettingsViewModel = hiltViewModel()
        val p by vm.notify.collectAsStateWithLifecycle()
        Label(stringResource(R.string.nav_notify_interval), stringResource(R.string.nav_notify_interval_summary))
        ChipChoices(NotifyPrefs.INTERVALS, p.intervalMinutes, vm::setInterval) { m ->
            if (m < 60) stringResource(R.string.nav_minutes, m) else stringResource(R.string.nav_hours, m / 60)
        }
    }
    item(key = "notify-quiet") {
        val vm: NavSettingsViewModel = hiltViewModel()
        val p by vm.notify.collectAsStateWithLifecycle()
        var editing by remember { mutableStateOf<Boolean?>(null) } // true = start, false = end
        Label(stringResource(R.string.nav_quiet_hours), stringResource(R.string.nav_quiet_hours_summary))
        ChipChoices(QuietMode.entries, p.quietMode, vm::setQuietMode) {
            stringResource(
                when (it) {
                    QuietMode.Off -> R.string.nav_quiet_off
                    QuietMode.NoNotifications -> R.string.nav_quiet_silent
                    QuietMode.NoChecks -> R.string.nav_quiet_no_checks
                },
            )
        }
        if (p.quietMode != QuietMode.Off) {
            Row(Modifier.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.nav_quiet_from))
                OutlinedButton(onClick = { editing = true }) { Text(QuietHours.format(p.quietStart)) }
                Text(stringResource(R.string.nav_quiet_to))
                OutlinedButton(onClick = { editing = false }) { Text(QuietHours.format(p.quietEnd)) }
            }
        }
        editing?.let { start ->
            TimeDialog(
                initial = if (start) p.quietStart else p.quietEnd,
                onPick = { if (start) vm.setQuietStart(it) else vm.setQuietEnd(it); editing = null },
                onDismiss = { editing = null },
            )
        }
    }
    item(key = "notify-muted") {
        val vm: NavSettingsViewModel = hiltViewModel()
        val p by vm.notify.collectAsStateWithLifecycle()
        Label(stringResource(R.string.nav_muted_channels), if (p.muted.isEmpty()) stringResource(R.string.nav_muted_none) else null)
        p.muted.entries.sortedBy { it.value }.forEach { (id, login) ->
            ListedChannelRow(Icons.Default.NotificationsOff, login, stringResource(R.string.nav_unmute, login)) { vm.unmute(id, login) }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TimeDialog(initial: Int, onPick: (Int) -> Unit, onDismiss: () -> Unit) {
    val state = rememberTimePickerState(initialHour = initial / 60, initialMinute = initial % 60, is24Hour = true)
    AlertDialog(
        onDismissRequest = onDismiss,
        text = { TimeInput(state) },
        confirmButton = { TextButton(onClick = { onPick(state.hour * 60 + state.minute) }) { Text(stringResource(R.string.save)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

/** Settings › Start screen: where the floating tab bar sits, the swipe zones, card avatars, the Mod tab. */
internal fun LazyListScope.startScreenSettings() {
    item(key = "home-bar") {
        val vm: NavSettingsViewModel = hiltViewModel()
        val top by vm.navBarAtTop.collectAsStateWithLifecycle()
        Heading(stringResource(R.string.nav_settings_start))
        Label(stringResource(R.string.nav_bar_position), stringResource(R.string.nav_bar_position_summary))
        ChipChoices(listOf(false, true), top, vm::setNavBarAtTop) { stringResource(if (it) R.string.nav_bar_top else R.string.nav_bar_bottom) }
    }
    item(key = "home-bar-labels") {
        val vm: NavSettingsViewModel = hiltViewModel()
        val labels by vm.navBarLabels.collectAsStateWithLifecycle()
        SwitchRow(stringResource(R.string.nav_bar_labels), stringResource(R.string.nav_bar_labels_summary), labels) { vm.setNavBarLabels(it) }
    }
    item(key = "home-swipe") {
        val vm: NavSettingsViewModel = hiltViewModel()
        val zones by vm.swipeZones.collectAsStateWithLifecycle()
        val barTop by vm.navBarAtTop.collectAsStateWithLifecycle()
        // Dragged locally, saved when let go.
        var split by remember(zones.split) { mutableFloatStateOf(zones.split) }
        val percent = (split * 100).roundToInt()
        Label(
            stringResource(R.string.nav_swipe_zones),
            stringResource(if (zones.pagesOnTop(barTop)) R.string.nav_swipe_pages_top else R.string.nav_swipe_categories_top, percent),
        )
        ValueSlider(
            stringResource(R.string.nav_swipe_zones), "$percent%",
            value = split,
            onValueChange = { split = it },
            onDone = { vm.setSwipeSplit(split) },
            range = SwipeZones.MIN_SPLIT..SwipeZones.MAX_SPLIT,
            steps = 11,
            modifier = Modifier.padding(horizontal = 16.dp),
        )
        SwitchRow(stringResource(R.string.nav_swipe_invert), stringResource(R.string.nav_swipe_invert_summary), zones.inverted) { vm.setSwipeInverted(it) }
    }
    item(key = "home-avatar") {
        val vm: NavSettingsViewModel = hiltViewModel()
        val corner by vm.avatarCorner.collectAsStateWithLifecycle()
        Label(stringResource(R.string.nav_card_avatar), stringResource(R.string.nav_card_avatar_summary))
        val corners = listOf(AvatarCorner.BottomStart, AvatarCorner.BottomEnd, AvatarCorner.TopStart, AvatarCorner.TopEnd, AvatarCorner.Off)
        ChipChoices(corners, corner, vm::setAvatarCorner) {
            stringResource(
                when (it) {
                    AvatarCorner.BottomStart -> R.string.nav_avatar_bottom_start
                    AvatarCorner.BottomEnd -> R.string.nav_avatar_bottom_end
                    AvatarCorner.TopStart -> R.string.nav_avatar_top_start
                    AvatarCorner.TopEnd -> R.string.nav_avatar_top_end
                    AvatarCorner.Off -> R.string.nav_avatar_off
                },
            )
        }
    }
    item(key = "home-mod-tab") {
        val vm: NavSettingsViewModel = hiltViewModel()
        val anyTime by vm.modTabAnyTime.collectAsStateWithLifecycle()
        SwitchRow(stringResource(R.string.nav_mod_any_time), stringResource(R.string.nav_mod_any_time_summary), anyTime) { vm.setModTabAnyTime(it) }
    }
    item(key = "home-muted") {
        val vm: NavSettingsViewModel = hiltViewModel()
        val hidden by vm.hidden.collectAsStateWithLifecycle()
        Label(stringResource(R.string.nav_hidden_channels), stringResource(if (hidden.isEmpty()) R.string.nav_hidden_none else R.string.nav_hidden_summary))
        hidden.entries.sortedBy { it.value }.forEach { (id, login) ->
            ListedChannelRow(Icons.Default.VisibilityOff, login, stringResource(R.string.nav_unhide, login)) { vm.unhide(id, login) }
        }
    }
}

/** Settings › Debug: opens the debug screen (log, report to share). */
@Composable
internal fun DebugRow() =
    LinkRow(stringResource(R.string.nav_debug), stringResource(R.string.nav_debug_summary), Icons.Default.BugReport, LocalAppActions.current.openDebug)

/** Settings › Twitch check: opens the page that tries what the app needs from Twitch. */
@Composable
internal fun TwitchCheckRow() =
    LinkRow(stringResource(R.string.check_title), stringResource(R.string.check_summary), Icons.Default.TaskAlt, LocalAppActions.current.openTwitchCheck)
