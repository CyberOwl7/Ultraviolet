package app.ultraviolet.ui.player

import androidx.annotation.StringRes
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalAccessibilityManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.semantics
import app.ultraviolet.R
import app.ultraviolet.settings.Gesture
import app.ultraviolet.settings.GestureAction
import app.ultraviolet.settings.GestureTiming
import app.ultraviolet.settings.PlayerUiPrefs
import app.ultraviolet.settings.actionFor
import kotlin.math.abs

/**
 * Counting taps on the video without making the single tap wait more than it has to.
 *
 * The trade-off: a single tap can only be told from the start of a double tap by waiting (Android's double-tap
 * timeout, ~300 ms, or the window chosen in Settings). So the wait only happens when a longer sequence has an action: with only a single-tap
 * action it fires on release; with single + double, the second tap fires at once and the single one ~300 ms late;
 * with a triple-tap action too, the double tap also waits ~300 ms for a possible third. A sequence whose length
 * has no action (two taps with nothing on double) counts as one tap.
 */
object TapCounting {
    const val MAX_TAPS = 3

    /** After the [taps]-th tap, whether another one could still change the outcome. */
    fun shouldWait(taps: Int, actionable: Set<Int>): Boolean = taps < MAX_TAPS && actionable.any { it > taps }

    /** The tap count whose action runs once a sequence of [taps] taps is over, or null for nothing. */
    fun resolve(taps: Int, actionable: Set<Int>): Int? = when {
        taps in actionable -> taps
        1 in actionable -> 1
        else -> null
    }

    /** Which tap counts have an action in [prefs]. */
    fun actionable(prefs: PlayerUiPrefs): Set<Int> =
        (1..MAX_TAPS).filter { prefs.actionFor(gestureFor(it)) != GestureAction.None }.toSet()

    fun gestureFor(taps: Int): Gesture = when (taps) {
        1 -> Gesture.SingleTap
        2 -> Gesture.DoubleTap
        else -> Gesture.TripleTap
    }
}

/** What a screen reader says of the video, and of what a tap and a long press on it do. */
class VideoLabel(val name: String, val tap: String, val longPress: String)

@Composable
fun videoLabel(prefs: PlayerUiPrefs): VideoLabel =
    VideoLabel(stringResource(R.string.player_picture), stringResource(actionLabel(prefs.singleTap)), stringResource(actionLabel(prefs.longPress)))

/**
 * How long controls stay up by themselves: [usual], or as long as the phone's "Time to take action" setting asks for;
 * with a screen reader they stay, as finding a button takes longer than that.
 */
@Composable
fun controlsTimeout(usual: Long): Long =
    LocalAccessibilityManager.current?.calculateRecommendedTimeoutMillis(usual, containsIcons = true, containsControls = true) ?: usual

/** The name of a gesture's [action], in Settings and for screen readers. */
@StringRes
internal fun actionLabel(action: GestureAction): Int = when (action) {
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
    GestureAction.SwitchStream -> R.string.switch_stream
}

/**
 * The gesture layer of the video: single / double / triple tap and long press, each running the action chosen in
 * Settings (see [TapCounting] for how taps are counted), with the tap window, long-press time and tap area chosen
 * there ([PlayerUiPrefs.tapWindowMs], [PlayerUiPrefs.longPressMs], [PlayerUiPrefs.tapArea]). Only taps and presses are taken: drags go on to
 * swipe-down-to-minimize and pinch-to-zoom, and a tap that turns into a drag is no tap.
 */
fun Modifier.playerGestures(prefs: PlayerUiPrefs, label: VideoLabel, onAction: (GestureAction) -> Unit): Modifier {
    val actionable = TapCounting.actionable(prefs)
    val longPress = prefs.longPress
    return semantics {
        // Accessibility: a tap does what a single tap does; a long press what a long press does.
        contentDescription = label.name
        if (prefs.singleTap != GestureAction.None) onClick(label.tap) { onAction(prefs.singleTap); true }
        if (longPress != GestureAction.None) onLongClick(label.longPress) { onAction(longPress); true }
    }.pointerInput(prefs) {
        val doubleTapTimeout = GestureTiming.resolve(prefs.tapWindowMs, viewConfiguration.doubleTapTimeoutMillis)
        val longPressTimeout = GestureTiming.resolve(prefs.longPressMs, viewConfiguration.longPressTimeoutMillis)
        val slop = viewConfiguration.touchSlop * prefs.tapArea.slopFactor
        awaitEachGesture {
            val first = awaitFirstDown()
            // The first press: released in time = a tap; held = a long press (if that has an action).
            val firstUp = withTimeoutOrNull(longPressTimeout) { waitForUpOrCancellation() }
            if (firstUp == null) {
                // Held, dragged away or taken by another gesture.
                if (longPress != GestureAction.None && currentEvent.changes.any { it.pressed && !it.isConsumed }) {
                    onAction(longPress)
                    // Swallow the rest of this press.
                    do {
                        val e = awaitPointerEvent(PointerEventPass.Initial)
                        e.changes.forEach { it.consume() }
                    } while (e.changes.any { it.pressed })
                }
                return@awaitEachGesture
            }
            var taps = 1
            while (TapCounting.shouldWait(taps, actionable)) {
                val next = withTimeoutOrNull(doubleTapTimeout) { awaitFirstDown() } ?: break
                // A tap elsewhere on the video starts its own sequence rather than counting here.
                if (abs(next.position.x - first.position.x) > slop || abs(next.position.y - first.position.y) > slop) break
                withTimeoutOrNull(longPressTimeout) { waitForUpOrCancellation() } ?: return@awaitEachGesture
                taps++
            }
            TapCounting.resolve(taps, actionable)?.let { onAction(prefs.actionFor(TapCounting.gestureFor(it))) }
        }
    }
}
