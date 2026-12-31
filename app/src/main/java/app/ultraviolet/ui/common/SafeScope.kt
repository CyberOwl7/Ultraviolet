package app.ultraviolet.ui.common

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import app.ultraviolet.background.keepRunning
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.plus

/**
 * [rememberCoroutineScope] for what a tap does besides moving things on screen (saving, sending, sharing): when that
 * fails with something nothing caught, only it ends ([keepRunning]). In Compose's own scope it would close the app.
 */
@Composable
fun rememberSafeScope(): CoroutineScope {
    val scope = rememberCoroutineScope()
    return remember(scope) { scope + SupervisorJob(scope.coroutineContext[Job]) + keepRunning }
}
