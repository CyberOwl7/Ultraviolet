package app.ultraviolet.ui.common

import android.app.PictureInPictureParams
import android.content.pm.PackageManager
import android.graphics.Rect
import android.os.Build
import android.util.Rational
import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.core.app.PictureInPictureModeChangedInfo
import androidx.core.util.Consumer
import kotlin.math.roundToInt

/**
 * Picture-in-picture for the activity: on while a stream plays (on the channel screen or in the mini player).
 * The window gets the video's own aspect ratio and grows out of where the video is on screen.
 */
class PipController(private val activity: ComponentActivity) {
    var enabled: Boolean = false
        private set
    private var aspect = Rational(16, 9)
    private var sourceRect: Rect? = null

    val supported: Boolean =
        activity.packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)

    fun setEnabled(on: Boolean) {
        if (on == enabled) return
        enabled = on
        apply()
        onEnabledChanged?.invoke(on)
    }

    /**
     * A channel video plays in the video player (its own player, not the live one [enabled] follows): leaving the
     * app goes into PiP by itself for it too. Back isn't changed for it (MainActivity's callback follows [enabled]).
     */
    var videoPlaying: Boolean = false
        private set

    fun setVideoPlaying(on: Boolean) {
        if (on == videoPlaying) return
        videoPlaying = on
        apply()
    }

    /** Told when [enabled] or [autoEnter] changes (MainActivity's back callback follows them). */
    var onEnabledChanged: ((Boolean) -> Unit)? = null

    /**
     * Whether leaving the app (Home, recent apps) goes into PiP by itself while [enabled]: Settings › Picture-in-picture
     * says per screen (the player, the mini player). The PiP button and back set to PiP work either way.
     */
    var autoEnter: Boolean = true
        private set

    fun setAutoEnter(on: Boolean) {
        if (on == autoEnter) return
        autoEnter = on
        apply()
        onEnabledChanged?.invoke(enabled)
    }

    /**
     * Leaves the app without going into picture-in-picture this once (back with Settings › Picture-in-picture
     * saying no): auto-enter is switched off, the task goes to the background, and [resume] restores it.
     */
    fun leaveWithoutPip() {
        if (supported) runCatching { activity.setPictureInPictureParams(params(false)) }
        activity.moveTaskToBack(true)
    }

    /** Back in the app: auto-enter as it was. */
    fun resume() = apply()

    /** The video's size; Android only allows ratios between 1:2.39 and 2.39:1, so extremes are clamped. */
    fun setVideoSize(width: Int, height: Int) {
        if (width <= 0 || height <= 0) return
        val ratio = (width.toFloat() / height).coerceIn(MIN_RATIO, MAX_RATIO)
        val next = Rational((ratio * 1000).roundToInt(), 1000)
        if (next == aspect) return
        aspect = next
        apply()
    }

    /** Where the video is drawn in the window: the PiP animation starts from there. */
    fun setSourceRect(rect: Rect?) {
        if (rect == sourceRect) return
        sourceRect = rect
        apply()
    }

    /** Enters PiP now (the PiP button, or leaving the app on Android 8-11, which has no auto-enter). */
    fun enter() {
        if (supported) runCatching { activity.enterPictureInPictureMode(params(true)) }
    }

    private fun apply() {
        if (supported) runCatching { activity.setPictureInPictureParams(params((enabled || videoPlaying) && autoEnter)) }
    }

    private fun params(autoEnter: Boolean): PictureInPictureParams {
        val builder = PictureInPictureParams.Builder().setAspectRatio(aspect)
        sourceRect?.let { builder.setSourceRectHint(it) }
        if (Build.VERSION.SDK_INT >= 31) builder.setAutoEnterEnabled(autoEnter).setSeamlessResizeEnabled(true)
        return builder.build()
    }

    private companion object {
        const val MIN_RATIO = 1 / 2.39f
        const val MAX_RATIO = 2.39f
    }
}

val LocalPip = staticCompositionLocalOf<PipController?> { null }

/** True while the activity is shown as a picture-in-picture window. [onExit] runs when it leaves PiP. */
@Composable
fun rememberIsInPip(onExit: (ComponentActivity) -> Unit = {}): Boolean {
    val activity = LocalActivity.current as? ComponentActivity ?: return false
    var inPip by remember { mutableStateOf(activity.isInPictureInPictureMode) }
    val exit by rememberUpdatedState(onExit)
    DisposableEffect(activity) {
        val listener = Consumer<PictureInPictureModeChangedInfo> { info ->
            val was = inPip
            inPip = info.isInPictureInPictureMode
            if (was && !inPip) exit(activity)
        }
        activity.addOnPictureInPictureModeChangedListener(listener)
        onDispose { activity.removeOnPictureInPictureModeChangedListener(listener) }
    }
    return inPip
}
