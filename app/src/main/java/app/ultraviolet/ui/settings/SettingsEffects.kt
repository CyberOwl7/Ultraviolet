package app.ultraviolet.ui.settings

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import kotlinx.coroutines.delay

/** What [read] says, read again on coming back from Android's own dialogs and settings (a permission, an exemption). */
@Composable
internal fun <T> rememberOnResume(read: () -> T): T {
    var value by remember { mutableStateOf(read()) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { value = read() }
    return value
}

/**
 * For a switch that turns notifications on: Android 13 and later ask the user first, and [set] gets the answer (at once
 * when it was given before). Switching off goes straight to [set].
 */
@Composable
internal fun rememberNotificationSwitch(set: (Boolean) -> Unit): (Boolean) -> Unit {
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted -> set(granted) }
    return { on -> if (on && Build.VERSION.SDK_INT >= 33) ask.launch(Manifest.permission.POST_NOTIFICATIONS) else set(on) }
}

/**
 * Saves [typed] text a moment after the last key, not on every one, and at once when its page goes away within that
 * pause (back, or scrolled away): [save] has to outlive the screen then.
 */
@Composable
internal fun <T> SaveTyped(typed: T, stored: T, save: (T) -> Unit) {
    val latest by rememberUpdatedState(typed)
    val saved by rememberUpdatedState(stored)
    val onSave by rememberUpdatedState(save)
    DisposableEffect(Unit) { onDispose { if (latest != saved) onSave(latest) } }
    LaunchedEffect(typed) {
        if (typed == stored) return@LaunchedEffect
        delay(SAVE_DELAY_MS)
        onSave(typed)
    }
}

private const val SAVE_DELAY_MS = 600L
