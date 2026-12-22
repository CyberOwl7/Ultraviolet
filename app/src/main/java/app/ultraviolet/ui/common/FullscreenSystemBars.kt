package app.ultraviolet.ui.common

import android.app.Activity
import android.content.pm.ActivityInfo
import android.os.Build
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalConfiguration
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat

/**
 * The status bar lies over black here (the player's strip, multi-view): light icons while it does, whatever the app's
 * theme. The light theme's dark ones made the clock and the battery disappear.
 */
@Composable
fun LightStatusBarIcons(activity: Activity?) {
    val dark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val darkNow by rememberUpdatedState(dark)
    fun set(lightBar: Boolean) {
        activity?.window?.let { WindowCompat.getInsetsController(it, it.decorView).isAppearanceLightStatusBars = lightBar }
    }
    LaunchedEffect(dark) {
        withFrameNanos {} // after the theme's own choice (MainActivity), made in the same frame
        set(false)
    }
    DisposableEffect(Unit) {
        screensOverBlack++
        onDispose { if (--screensOverBlack == 0) set(!darkNow) }
    }
}

/** Screens with [LightStatusBarIcons] now: from one to the next both are there for a moment, and only the last one to go undoes it. */
private var screensOverBlack = 0

/**
 * Landscape is full screen: system bars hidden, back on a swipe. Bars come back on leaving landscape or the screen,
 * and the orientation is released when the screen goes.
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
        onDispose { controller?.show(WindowInsetsCompat.Type.systemBars()) }
    }
    DisposableEffect(Unit) { onDispose { activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED } }
}

/**
 * Whether the full screen button does something: it turns the screen, which Android 16 and later no longer let an app do
 * on tablets and unfolded foldables.
 */
@Composable
fun canTurnScreen(): Boolean = Build.VERSION.SDK_INT < 36 || LocalConfiguration.current.smallestScreenWidthDp < 600
