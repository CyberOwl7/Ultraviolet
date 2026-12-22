package app.ultraviolet.ui.settings

import android.content.Context
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.NotificationsOff
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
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
import app.ultraviolet.notify.LiveCheckWorker
import app.ultraviolet.notify.NotificationPrefs
import app.ultraviolet.notify.NotifyPrefs
import app.ultraviolet.notify.QuietHours
import app.ultraviolet.notify.QuietMode
import app.ultraviolet.settings.SettingsStore
import app.ultraviolet.ui.home.AvatarCorner
import app.ultraviolet.ui.home.HomePrefs
import app.ultraviolet.ui.home.SwipeZones
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.runtime.mutableFloatStateOf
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
) : ViewModel() {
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
internal fun LazyListScope.notificationTimerSettings(enabled: Boolean) {
    if (!enabled) return
    item(key = "notify-interval") {
        val vm: NavSettingsViewModel = hiltViewModel()
        val p by vm.notify.collectAsStateWithLifecycle()
        Column(Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) {
            Text(stringResource(R.string.nav_notify_interval), style = MaterialTheme.typography.bodyLarge)
            Text(stringResource(R.string.nav_notify_interval_summary), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row(Modifier.padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                NotifyPrefs.INTERVALS.forEach { m ->
                    FilterChip(
                        selected = p.intervalMinutes == m,
                        onClick = { vm.setInterval(m) },
                        label = { Text(if (m < 60) stringResource(R.string.nav_minutes, m) else stringResource(R.string.nav_hours, m / 60)) },
                    )
                }
            }
        }
    }
    item(key = "notify-quiet") {
        val vm: NavSettingsViewModel = hiltViewModel()
        val p by vm.notify.collectAsStateWithLifecycle()
        var editing by remember { mutableStateOf<Boolean?>(null) } // true = start, false = end
        Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
            Text(stringResource(R.string.nav_quiet_hours), style = MaterialTheme.typography.bodyLarge)
            Text(stringResource(R.string.nav_quiet_hours_summary), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row(Modifier.padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(
                    QuietMode.Off to R.string.nav_quiet_off,
                    QuietMode.NoNotifications to R.string.nav_quiet_silent,
                    QuietMode.NoChecks to R.string.nav_quiet_no_checks,
                ).forEach { (mode, label) ->
                    FilterChip(selected = p.quietMode == mode, onClick = { vm.setQuietMode(mode) }, label = { Text(stringResource(label)) })
                }
            }
            if (p.quietMode != QuietMode.Off) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(stringResource(R.string.nav_quiet_from))
                    OutlinedButton(onClick = { editing = true }) { Text(QuietHours.format(p.quietStart)) }
                    Text(stringResource(R.string.nav_quiet_to))
                    OutlinedButton(onClick = { editing = false }) { Text(QuietHours.format(p.quietEnd)) }
                }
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
        Column(Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) {
            Text(stringResource(R.string.nav_muted_channels), style = MaterialTheme.typography.bodyLarge)
            if (p.muted.isEmpty()) {
                Text(stringResource(R.string.nav_muted_none), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            p.muted.entries.sortedBy { it.value }.forEach { (id, login) ->
                ListItem(
                    leadingContent = { Icon(Icons.Default.NotificationsOff, null) },
                    trailingContent = {
                        IconButton(onClick = { vm.unmute(id, login) }) { Icon(Icons.Default.Close, stringResource(R.string.nav_unmute, login)) }
                    },
                    headlineContent = { Text(login) },
                )
            }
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
@OptIn(ExperimentalLayoutApi::class)
internal fun LazyListScope.startScreenSettings() {
    item(key = "home-divider") { HorizontalDivider(Modifier.padding(vertical = 8.dp)) }
    item(key = "home-bar") {
        val vm: NavSettingsViewModel = hiltViewModel()
        val top by vm.navBarAtTop.collectAsStateWithLifecycle()
        Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
            Text(stringResource(R.string.nav_settings_start), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
            Text(stringResource(R.string.nav_bar_position), style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(top = 4.dp))
            Text(stringResource(R.string.nav_bar_position_summary), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row(Modifier.padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(selected = !top, onClick = { vm.setNavBarAtTop(false) }, label = { Text(stringResource(R.string.nav_bar_bottom)) })
                FilterChip(selected = top, onClick = { vm.setNavBarAtTop(true) }, label = { Text(stringResource(R.string.nav_bar_top)) })
            }
        }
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
        Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
            Text(stringResource(R.string.nav_swipe_zones), style = MaterialTheme.typography.bodyLarge)
            Text(
                stringResource(if (zones.pagesOnTop(barTop)) R.string.nav_swipe_pages_top else R.string.nav_swipe_categories_top, percent),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Slider(
                value = split,
                onValueChange = { split = it },
                onValueChangeFinished = { vm.setSwipeSplit(split) },
                valueRange = SwipeZones.MIN_SPLIT..SwipeZones.MAX_SPLIT,
                steps = 11,
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.nav_swipe_invert))
                    Text(stringResource(R.string.nav_swipe_invert_summary), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Switch(checked = zones.inverted, onCheckedChange = { vm.setSwipeInverted(it) })
            }
        }
    }
    item(key = "home-avatar") {
        val vm: NavSettingsViewModel = hiltViewModel()
        val corner by vm.avatarCorner.collectAsStateWithLifecycle()
        Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
            Text(stringResource(R.string.nav_card_avatar), style = MaterialTheme.typography.bodyLarge)
            Text(stringResource(R.string.nav_card_avatar_summary), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            FlowRow(Modifier.padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(
                    AvatarCorner.BottomStart to R.string.nav_avatar_bottom_start,
                    AvatarCorner.BottomEnd to R.string.nav_avatar_bottom_end,
                    AvatarCorner.TopStart to R.string.nav_avatar_top_start,
                    AvatarCorner.TopEnd to R.string.nav_avatar_top_end,
                    AvatarCorner.Off to R.string.nav_avatar_off,
                ).forEach { (c, label) ->
                    FilterChip(selected = corner == c, onClick = { vm.setAvatarCorner(c) }, label = { Text(stringResource(label)) })
                }
            }
        }
    }
    item(key = "home-mod-tab") {
        val vm: NavSettingsViewModel = hiltViewModel()
        val anyTime by vm.modTabAnyTime.collectAsStateWithLifecycle()
        Row(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.nav_mod_any_time), style = MaterialTheme.typography.bodyLarge)
                Text(stringResource(R.string.nav_mod_any_time_summary), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Switch(checked = anyTime, onCheckedChange = { vm.setModTabAnyTime(it) })
        }
    }
    item(key = "home-muted") {
        val vm: NavSettingsViewModel = hiltViewModel()
        val hidden by vm.hidden.collectAsStateWithLifecycle()
        Column(Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) {
            Text(stringResource(R.string.nav_hidden_channels), style = MaterialTheme.typography.bodyLarge)
            Text(stringResource(if (hidden.isEmpty()) R.string.nav_hidden_none else R.string.nav_hidden_summary), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            hidden.entries.sortedBy { it.value }.forEach { (id, login) ->
                ListItem(
                    leadingContent = { Icon(Icons.Default.VisibilityOff, null) },
                    trailingContent = {
                        IconButton(onClick = { vm.unhide(id, login) }) { Icon(Icons.Default.Close, stringResource(R.string.nav_unhide, login)) }
                    },
                    headlineContent = { Text(login) },
                )
            }
        }
    }
}

/** Settings › Debug: opens the debug screen (log, report to share). */
internal fun LazyListScope.debugSettings() {
    item(key = "debug") {
        val actions = LocalAppActions.current
        Row(
            Modifier.fillMaxWidth().clickable(onClick = actions.openDebug).padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Default.BugReport, null, Modifier.padding(end = 16.dp))
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.nav_debug), style = MaterialTheme.typography.titleMedium)
                Text(stringResource(R.string.nav_debug_summary), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null)
        }
    }
}
