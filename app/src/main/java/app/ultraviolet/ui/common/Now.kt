package app.ultraviolet.ui.common

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import kotlinx.coroutines.delay

/** The wall clock, ticking every [periodMs] while composed (for countdowns). */
@Composable
internal fun rememberNow(periodMs: Long = 1_000): Long {
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(periodMs) {
        while (true) {
            now = System.currentTimeMillis()
            delay(periodMs - now % periodMs)
        }
    }
    return now
}

/** The whole seconds until [endsAtMillis], counting down while composed; null when it is over or not known. */
@Composable
internal fun secondsLeft(endsAtMillis: Long?): Int? =
    endsAtMillis?.let { ((it - rememberNow()) / 1000).toInt() }?.takeIf { it > 0 }
