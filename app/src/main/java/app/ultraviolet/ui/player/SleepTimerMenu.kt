package app.ultraviolet.ui.player

import androidx.compose.foundation.layout.Box
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Snooze
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import app.ultraviolet.R
import app.ultraviolet.ui.common.AppDropdownMenu
import app.ultraviolet.ui.common.AppMenuItem
import app.ultraviolet.ui.common.rememberNow

/** "Sleep timer" in the player menu, with the minutes left while it runs; a submenu picks the time or turns it off. */
@Composable
fun SleepTimerMenuItem(onPicked: () -> Unit) {
    val endsAt by app.ultraviolet.playback.SleepTimer.endsAt.collectAsState()
    var choose by remember { mutableStateOf(false) }
    // The minutes left, read again every 30 s while the menu is open.
    val left = app.ultraviolet.playback.SleepTimer.minutesLeft(endsAt, rememberNow(30_000))
    Box {
        AppMenuItem(
            text = { Text(if (left != null) stringResource(R.string.sleep_timer_left, left) else stringResource(R.string.sleep_timer)) },
            leadingIcon = { Icon(Icons.Default.Snooze, null) },
            onClick = { choose = true },
        )
        AppDropdownMenu(choose, onDismissRequest = { choose = false }) {
            app.ultraviolet.playback.SleepTimer.CHOICES.forEach { minutes ->
                AppMenuItem(text = { Text(pluralStringResource(R.plurals.sleep_timer_minutes, minutes, minutes)) }, onClick = {
                    app.ultraviolet.playback.SleepTimer.set(minutes)
                    choose = false
                    onPicked()
                })
            }
            if (endsAt != null) {
                AppMenuItem(text = { Text(stringResource(R.string.sleep_timer_off)) }, onClick = {
                    app.ultraviolet.playback.SleepTimer.cancel()
                    choose = false
                    onPicked()
                })
            }
        }
    }
}
