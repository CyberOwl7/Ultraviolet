package app.ultraviolet.ui.settings

import androidx.annotation.StringRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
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
import app.ultraviolet.settings.AwayAction
import app.ultraviolet.settings.CutoutMode
import app.ultraviolet.settings.PlayerBackAction
import app.ultraviolet.settings.Gesture
import app.ultraviolet.settings.GestureAction
import app.ultraviolet.settings.GestureTiming
import app.ultraviolet.settings.NotificationArtwork
import app.ultraviolet.settings.PlayerUiPrefs
import app.ultraviolet.settings.PlayerUiSettings
import app.ultraviolet.settings.ResizeMode
import app.ultraviolet.settings.TapArea
import app.ultraviolet.settings.actionFor
import app.ultraviolet.twitch.playback.QualityPreference
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject
import app.ultraviolet.ui.common.AppDropdownMenu
import app.ultraviolet.ui.common.ChoiceMenuItem
import app.ultraviolet.ui.common.MenuValue

@HiltViewModel
class PlayerSettingsViewModel @Inject constructor(private val settings: PlayerUiSettings) : ViewModel() {
    val prefs = settings.prefs.stateIn(viewModelScope, SharingStarted.Eagerly, PlayerUiPrefs())
    fun setWifiQuality(q: QualityPreference) = viewModelScope.launch { settings.setWifiQuality(q) }
    fun setMobileQuality(q: QualityPreference) = viewModelScope.launch { settings.setMobileQuality(q) }
    fun setResizeMode(mode: ResizeMode) = viewModelScope.launch { settings.setResizeMode(mode) }
    fun setCutout(mode: CutoutMode) = viewModelScope.launch { settings.setCutout(mode) }
    fun setGesture(gesture: Gesture, action: GestureAction) = viewModelScope.launch { settings.setGesture(gesture, action) }
    fun setTapWindow(ms: Int) = viewModelScope.launch { settings.setTapWindow(ms) }
    fun setLongPressTime(ms: Int) = viewModelScope.launch { settings.setLongPressTime(ms) }
    fun setTapArea(area: TapArea) = viewModelScope.launch { settings.setTapArea(area) }
    fun setGestureHaptics(on: Boolean) = viewModelScope.launch { settings.setGestureHaptics(on) }
    fun setVideoSwipes(on: Boolean) = viewModelScope.launch { settings.setVideoSwipes(on) }
    fun setBackToPip(on: Boolean) = viewModelScope.launch { settings.setBackToPip(on) }
    fun setPlayerBack(a: PlayerBackAction) = viewModelScope.launch { settings.setPlayerBack(a) }
    fun setPipLeavingPlayer(on: Boolean) = viewModelScope.launch { settings.setPipLeavingPlayer(on) }
    fun setPipLeavingMini(on: Boolean) = viewModelScope.launch { settings.setPipLeavingMini(on) }
    fun setPipWhileLurking(on: Boolean) = viewModelScope.launch { settings.setPipWhileLurking(on) }
    fun setLurkInPip(on: Boolean) = viewModelScope.launch { settings.setLurkInPip(on) }
    fun setAway(a: AwayAction) = viewModelScope.launch { settings.setAway(a) }
    fun setScreenOff(a: AwayAction?) = viewModelScope.launch { settings.setScreenOff(a) }
    fun setPipClosed(a: AwayAction) = viewModelScope.launch { settings.setPipClosed(a) }
    fun setEndAutoLurk(on: Boolean) = viewModelScope.launch { settings.setEndAutoLurk(on) }
    fun setNotificationArtwork(art: NotificationArtwork) = viewModelScope.launch { settings.setNotificationArtwork(art) }
}

/** Settings › Player: default quality per network, video size, the camera cutout, gestures on the video. */
internal fun LazyListScope.playerSettings() {
    item { PlayerSettingsSection() }
}

@Composable
private fun PlayerSettingsSection(vm: PlayerSettingsViewModel = hiltViewModel()) {
    val prefs by vm.prefs.collectAsStateWithLifecycle()
    Column {
        Text(
            stringResource(R.string.settings_player),
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
        )
        LatencySettingsRows()
        ChoiceRow(R.string.quality_wifi, prefs.wifiQuality, QualityPreference.entries, ::qualityLabel, vm::setWifiQuality)
        ChoiceRow(R.string.quality_mobile, prefs.mobileQuality, QualityPreference.entries, ::qualityLabel, vm::setMobileQuality)
        Hint(R.string.quality_network_summary)
        ChoiceRow(R.string.resize_mode, prefs.resizeMode, ResizeMode.entries, ::resizeLabel, vm::setResizeMode)
        Hint(R.string.resize_summary)
        ChoiceRow(R.string.cutout_mode, prefs.cutout, CutoutMode.entries, ::cutoutLabel, vm::setCutout)
        Hint(R.string.cutout_summary)
        Text(
            stringResource(R.string.gestures_title),
            style = MaterialTheme.typography.bodyLarge,
            modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp),
        )
        Hint(R.string.gestures_summary)
        for (gesture in Gesture.entries) {
            ChoiceRow(gestureLabel(gesture), prefs.actionFor(gesture), GestureAction.entries, ::actionLabel) { vm.setGesture(gesture, it) }
        }
        DelayRow(R.string.gesture_tap_window, prefs.tapWindowMs, GestureTiming.TAP_WINDOWS, vm::setTapWindow)
        Hint(R.string.gesture_tap_window_summary)
        DelayRow(R.string.gesture_long_press_time, prefs.longPressMs, GestureTiming.LONG_PRESSES, vm::setLongPressTime)
        ChoiceRow(R.string.gesture_tap_area, prefs.tapArea, TapArea.entries, ::tapAreaLabel, vm::setTapArea)
        Hint(R.string.gesture_tap_area_summary)
        SwitchRow(
            stringResource(R.string.gesture_haptics),
            stringResource(R.string.gesture_haptics_summary),
            prefs.gestureHaptics,
            vm::setGestureHaptics,
        )
        SwitchRow(
            stringResource(R.string.video_swipes),
            stringResource(R.string.video_swipes_summary),
            prefs.videoSwipes,
            vm::setVideoSwipes,
        )
        ChoiceRow(R.string.notification_artwork, prefs.notificationArtwork, NotificationArtwork.entries, ::artworkLabel, vm::setNotificationArtwork)
        Hint(R.string.notification_artwork_summary)
    }
}

/** A delay setting: "Android default" for 0, else the milliseconds. */
@Composable
private fun DelayRow(@StringRes title: Int, current: Int, options: List<Int>, onChoose: (Int) -> Unit) =
    ChoiceMenuRow(title, current, options, {
        if (it <= 0) stringResource(R.string.gesture_delay_default) else stringResource(R.string.gesture_delay_ms, it)
    }, onChoose)

@StringRes
private fun tapAreaLabel(area: TapArea): Int = when (area) {
    TapArea.Small -> R.string.tap_area_small
    TapArea.Normal -> R.string.tap_area_normal
    TapArea.Large -> R.string.tap_area_large
}

@Composable
internal fun Hint(@StringRes text: Int) = Hint(stringResource(text))

/** A setting with a few options: its name, the current choice; tap for the list. */
@Composable
internal fun <T> ChoiceRow(@StringRes title: Int, current: T, options: List<T>, label: (T) -> Int, onChoose: (T) -> Unit) =
    ChoiceMenuRow(title, current, options, { stringResource(label(it)) }, onChoose)

/** A setting with a few options, labelled by [label]: its name, the current choice; tap for the list. */
@Composable
internal fun <T> ChoiceMenuRow(@StringRes title: Int, current: T, options: List<T>, label: @Composable (T) -> String, onChoose: (T) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        Row(
            Modifier.fillMaxWidth().clickable { open = true }.padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(stringResource(title), style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
            MenuValue(label(current), open)
        }
        AppDropdownMenu(open, onDismissRequest = { open = false }, modifier = Modifier.align(Alignment.TopEnd)) {
            options.forEach { option ->
                ChoiceMenuItem(label(option), option == current, onClick = {
                    open = false
                    onChoose(option)
                })
            }
        }
    }
}

@StringRes
private fun qualityLabel(q: QualityPreference): Int = when (q) {
    QualityPreference.Auto -> R.string.quality_pref_auto
    QualityPreference.Source -> R.string.quality_pref_source
    QualityPreference.P1080 -> R.string.quality_pref_1080
    QualityPreference.P720 -> R.string.quality_pref_720
    QualityPreference.P480 -> R.string.quality_pref_480
    QualityPreference.P360 -> R.string.quality_pref_360
    QualityPreference.P160 -> R.string.quality_pref_160
    QualityPreference.AudioOnly -> R.string.quality_pref_audio
}

@StringRes
private fun artworkLabel(art: NotificationArtwork): Int = when (art) {
    NotificationArtwork.VideoFrame -> R.string.notification_artwork_frame
    NotificationArtwork.Avatar -> R.string.notification_artwork_avatar
    NotificationArtwork.Category -> R.string.notification_artwork_category
    NotificationArtwork.None -> R.string.notification_artwork_none
}

@StringRes
private fun resizeLabel(mode: ResizeMode): Int = when (mode) {
    ResizeMode.Fit -> R.string.resize_fit
    ResizeMode.Fill -> R.string.resize_fill
    ResizeMode.Stretch -> R.string.resize_stretch
}

@StringRes
private fun cutoutLabel(mode: CutoutMode): Int = when (mode) {
    CutoutMode.Avoid -> R.string.cutout_avoid
    CutoutMode.Extend -> R.string.cutout_extend
}

@StringRes
private fun gestureLabel(gesture: Gesture): Int = when (gesture) {
    Gesture.SingleTap -> R.string.gesture_single
    Gesture.DoubleTap -> R.string.gesture_double
    Gesture.TripleTap -> R.string.gesture_triple
    Gesture.LongPress -> R.string.gesture_long
}

@StringRes
private fun actionLabel(action: GestureAction): Int = when (action) {
    GestureAction.None -> R.string.action_none
    GestureAction.ToggleControls -> R.string.action_controls
    GestureAction.ToggleChat -> R.string.action_chat
    GestureAction.ToggleFullscreen -> R.string.action_fullscreen
    GestureAction.PlayPause -> R.string.action_play_pause
    GestureAction.Mute -> R.string.action_mute
    GestureAction.ToggleZoom -> R.string.action_zoom
    GestureAction.JumpToLive -> R.string.action_live
    GestureAction.PictureInPicture -> R.string.action_pip
    GestureAction.Clip -> R.string.action_clip
}
