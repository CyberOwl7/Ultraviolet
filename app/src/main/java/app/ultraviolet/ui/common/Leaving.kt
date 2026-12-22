package app.ultraviolet.ui.common

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier

/**
 * [content] for [value] while there is one. When it goes (null), the last one stays on screen until [exit] is over,
 * so it fades out whole instead of going blank at once. The default only fades: where the space around it should
 * glide too, the parent does that (`animateContentSize`) once this is gone.
 */
@Composable
fun <T : Any> Leaving(
    value: T?,
    modifier: Modifier = Modifier,
    enter: EnterTransition = fadeIn(Motion.enter()),
    exit: ExitTransition = fadeOut(Motion.exit()),
    content: @Composable (T) -> Unit,
) {
    val last = remember { Last<T>() }
    if (value != null) last.value = value
    AnimatedVisibility(visible = value != null, modifier = modifier, enter = enter, exit = exit) {
        (value ?: last.value)?.let { content(it) }
    }
}

private class Last<T : Any>(var value: T? = null)
