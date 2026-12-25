package app.ultraviolet.ui.common

import android.content.Context
import android.provider.Settings
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.platform.LocalContext
import coil3.request.ImageRequest
import coil3.request.crossfade
import kotlinx.coroutines.currentCoroutineContext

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

    /** Things leaving: a little longer than [SHORT], so they are seen going. */
    const val EXIT = 200

    /** Card slides between screens (NavMotion): long enough to follow, short enough not to wait for. */
    const val SLIDE = 360

    /** Images fading in over their placeholder. */
    const val CROSSFADE = 180

    /** Material 3 "emphasized" easings. */
    val Emphasized = CubicBezierEasing(0.2f, 0f, 0f, 1f)
    val EmphasizedDecelerate = CubicBezierEasing(0.05f, 0.7f, 0.1f, 1f)

    /**
     * For what leaves in place. Not Material's "emphasized accelerate": that stays nearly still for most of its time
     * and does two thirds of the way in the last fifth, which on a fade looks like vanishing.
     */
    val Accelerate = CubicBezierEasing(0.3f, 0f, 1f, 1f)

    /**
     * For what travels the whole screen. [Emphasized] is halfway there after a sixth of its time, so two or three late
     * frames at the start (the screen under it being built) swallowed the movement; this spreads it out.
     */
    val Glide = CubicBezierEasing(0.35f, 0f, 0.15f, 1f)

    /**
     * For what the back gesture moves: about as far as the finger (the gesture's progress is the animation's time),
     * slowing down only towards the end, which plays by itself once the finger lets go.
     */
    val Follow = CubicBezierEasing(0.5f, 0.5f, 0.6f, 1f)

    fun <T> enter(duration: Int = MEDIUM, delay: Int = 0): FiniteAnimationSpec<T> = tween(duration, delay, EmphasizedDecelerate)
    fun <T> exit(duration: Int = EXIT): FiniteAnimationSpec<T> = tween(duration, 0, Accelerate)
    fun <T> move(duration: Int = MEDIUM): FiniteAnimationSpec<T> = tween(duration, 0, Emphasized)

    /** A card sliding in or out (and what moves with it): see [Glide]. */
    fun <T> slide(duration: Int = SLIDE): FiniteAnimationSpec<T> = tween(duration, 0, Glide)

    /** The same while the back gesture moves it: see [Follow]. */
    fun <T> follow(duration: Int = SLIDE): FiniteAnimationSpec<T> = tween(duration, 0, Follow)

    /**
     * Runs [onStep] from 0 to 1 over [duration] ms, once a frame. Unlike Compose's own animations, a late frame holds
     * it up instead of making it skip ahead ([SteadyClock]): for movements that start together with heavy work, such as
     * the screen under them being built. Follows the system's animation scale; at 0 it goes straight to the end.
     */
    suspend fun glide(duration: Int, easing: Easing = Glide, onStep: (Float) -> Unit) {
        val scale = currentCoroutineContext()[MotionDurationScale]?.scaleFactor ?: 1f
        val total = duration * 1_000_000f * scale
        val clock = SteadyClock()
        var t = if (total > 0f) 0f else 1f
        while (t < 1f) {
            withFrameNanos { now ->
                t = (clock.tick(now) / total).coerceAtMost(1f)
                if (t < 1f) onStep(easing.transform(t))
            }
        }
        onStep(1f)
    }

    /** The user turned animations off (Accessibility › Remove animations, or an animator scale of 0). */
    fun animationsOff(context: Context): Boolean =
        runCatching { Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f }
            .getOrDefault(false)
}

/** An animation's own time: goes on with the frames, but by at most [maxStepNanos] from one to the next. */
internal class SteadyClock(private val maxStepNanos: Long = 34_000_000L) {
    private var last: Long? = null
    private var played = 0L

    /** The time played at the frame at [frameNanos]; 0 at the first one. */
    fun tick(frameNanos: Long): Long {
        last?.let { played += (frameNanos - it).coerceIn(0L, maxStepNanos) }
        last = frameNanos
        return played
    }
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
