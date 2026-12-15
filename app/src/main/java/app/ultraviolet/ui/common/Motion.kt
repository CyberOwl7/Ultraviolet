package app.ultraviolet.ui.common

import android.content.Context
import android.provider.Settings
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import coil3.request.ImageRequest
import coil3.request.crossfade

/**
 * The app's motion: short, calm, Material-style durations and easings, in one place so screens feel alike.
 *
 * Android's "Remove animations" (Accessibility) and the developer animation scale are respected by Compose itself:
 * its animations run on a clock scaled by `Settings.Global.ANIMATOR_DURATION_SCALE`, and at 0 they jump to the end.
 * Only things outside Compose's clock (Coil's crossfade) need [animationsOff].
 */
object Motion {
    /** Small things: fades of icons, chips, the tab indicator. */
    const val SHORT = 150

    /** Most transitions: pages, banners, panels. */
    const val MEDIUM = 250

    /** Card slides between screens (NavMotion): long enough to follow, short enough not to wait for. */
    const val SLIDE = 320

    /** Images fading in over their placeholder. */
    const val CROSSFADE = 180

    /** Material 3 "emphasized" easings. */
    val Emphasized = CubicBezierEasing(0.2f, 0f, 0f, 1f)
    val EmphasizedDecelerate = CubicBezierEasing(0.05f, 0.7f, 0.1f, 1f)
    val EmphasizedAccelerate = CubicBezierEasing(0.3f, 0f, 0.8f, 0.15f)

    fun <T> enter(duration: Int = MEDIUM, delay: Int = 0): FiniteAnimationSpec<T> = tween(duration, delay, EmphasizedDecelerate)
    fun <T> exit(duration: Int = SHORT): FiniteAnimationSpec<T> = tween(duration, 0, EmphasizedAccelerate)
    fun <T> move(duration: Int = MEDIUM): FiniteAnimationSpec<T> = tween(duration, 0, Emphasized)

    /** A card sliding into place (and what moves with it): emphasized, so it starts quick and settles softly. */
    fun <T> slide(duration: Int = SLIDE): FiniteAnimationSpec<T> = tween(duration, 0, Emphasized)

    /** The user turned animations off (Accessibility › Remove animations, or an animator scale of 0). */
    fun animationsOff(context: Context): Boolean =
        runCatching { Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f }
            .getOrDefault(false)
}

/**
 * An image request for [url] that fades in instead of popping in (avatars, box art). No fade with animations off.
 * Null for a blank URL, so the placeholder background shows.
 */
@Composable
fun rememberCrossfadeImage(url: String?): ImageRequest? {
    val context = LocalContext.current
    return remember(url) {
        url?.takeIf { it.isNotBlank() }?.let {
            ImageRequest.Builder(context).data(it).crossfade(if (Motion.animationsOff(context)) 0 else Motion.CROSSFADE).build()
        }
    }
}
