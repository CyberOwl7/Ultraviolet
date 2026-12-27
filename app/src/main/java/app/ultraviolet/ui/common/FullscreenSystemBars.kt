package app.ultraviolet.ui.common

import android.app.Activity
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.os.Build
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.FullscreenExit
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import app.ultraviolet.R

/** How many screens with [LightStatusBarIcons] are there: from one to the next both are for a moment. */
var screensOverBlack by mutableIntStateOf(0)
    private set

/**
 * The status bar lies over black here (the player's strip, multi-view): MainActivity gives it light icons while it does,
 * whatever the app's theme. The light theme's dark ones made the clock and the battery disappear.
 */
@Composable
fun LightStatusBarIcons() = DisposableEffect(Unit) {
    screensOverBlack++
    onDispose { screensOverBlack-- }
}

/** Whether a panel in the app's colours covers that black (the menu over a channel): the icons follow the theme again. */
var panelOverBlack by mutableStateOf(false)
    private set

@Composable
fun ThemedStatusBarIcons() = DisposableEffect(Unit) {
    panelOverBlack = true
    onDispose { panelOverBlack = false }
}

/** How many screens with [FullscreenSystemBars] are there: from one to the next (another stream picked) both are for a moment. */
private var fullscreenScreens = 0

/**
 * Landscape is full screen: system bars hidden, back on a swipe. Bars come back on leaving landscape or the screen,
 * and the orientation is released when the screen goes, unless another such screen took its place: from one stream to
 * the next it stays full screen, instead of the picture turning upright in between.
 */
@Composable
fun FullscreenSystemBars(activity: Activity?, landscape: Boolean) {
    DisposableEffect(landscape) {
        val window = activity?.window
        val controller = window?.let { WindowCompat.getInsetsController(it, it.decorView) }
        if (landscape) {
            controller?.hide(WindowInsetsCompat.Type.systemBars())
            controller?.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        } else {
            controller?.show(WindowInsetsCompat.Type.systemBars())
        }
        onDispose {}
    }
    DisposableEffect(activity) {
        fullscreenScreens++
        onDispose {
            if (--fullscreenScreens == 0) {
                activity?.window?.let { WindowCompat.getInsetsController(it, it.decorView).show(WindowInsetsCompat.Type.systemBars()) }
                activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            }
        }
    }
}

/**
 * Turns the screen on its side for full screen, and back. Null where that does nothing: Android 16 and later no longer let
 * an app turn the screen of tablets and unfolded foldables.
 */
@Composable
fun rememberFullscreenToggle(activity: Activity?): (() -> Unit)? {
    if (Build.VERSION.SDK_INT >= 36 && LocalConfiguration.current.smallestScreenWidthDp >= 600) return null
    return remember(activity) {
        {
            val landscape = activity?.resources?.configuration?.orientation == Configuration.ORIENTATION_LANDSCAPE
            activity?.requestedOrientation =
                if (landscape) ActivityInfo.SCREEN_ORIENTATION_USER_PORTRAIT else ActivityInfo.SCREEN_ORIENTATION_USER_LANDSCAPE
        }
    }
}

/** The full screen button over a video. */
@Composable
fun FullscreenButton(landscape: Boolean, onClick: () -> Unit) = IconButton(onClick = onClick) {
    Icon(
        if (landscape) Icons.Default.FullscreenExit else Icons.Default.Fullscreen,
        stringResource(if (landscape) R.string.video_exit_fullscreen else R.string.fullscreen),
        tint = Color.White,
    )
}
