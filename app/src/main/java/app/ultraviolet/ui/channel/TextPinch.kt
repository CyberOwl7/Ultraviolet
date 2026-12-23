package app.ultraviolet.ui.channel

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import app.ultraviolet.chat.ChatDisplaySettings
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * The chat's text size while two fingers change it. In steps of [STEP], as each one lays every line in sight out again;
 * the fingers' own size ([exact]) is kept apart, so slow pinches add up. Saved when the fingers lift.
 */
@Stable
internal class TextPinch(private val saved: () -> Float, private val onSave: (Float) -> Unit) {
    /** The size picked, until the saved one says the same. */
    private var picked by mutableStateOf<Float?>(null)
    private var exact: Float? = null

    /** The size to show over the chat: while the fingers are on it. */
    var shown by mutableStateOf<Float?>(null)
        private set

    fun scale(saved: Float): Float = picked ?: saved

    fun zoom(by: Float) {
        val now = ((exact ?: picked ?: saved()) * by).coerceIn(ChatDisplaySettings.MIN_TEXT_SCALE, ChatDisplaySettings.MAX_TEXT_SCALE)
        exact = now
        val step = (now / STEP).roundToInt() * STEP
        // (Not a step away yet: a size from Settings between two steps, such as 125 %, stays as it is.)
        if (shown == null && abs(now - saved()) < STEP / 2) return
        picked = step
        shown = step
    }

    fun end() {
        exact = null
        shown = null
        picked?.let { if (abs(it - saved()) < 0.001f) picked = null else onSave(it) }
    }

    /** The saved size changed (to the one picked here, or in Settings): it counts again. */
    fun savedChanged() {
        if (exact == null) picked = null
    }

    private companion object {
        const val STEP = 0.05f
    }
}

@Composable
internal fun rememberTextPinch(decor: ChatDecor): TextPinch {
    val saved = decor.prefs.textScale
    val latestSaved by rememberUpdatedState(saved)
    val latestSave by rememberUpdatedState(decor.onTextScale)
    val pinch = remember { TextPinch({ latestSaved }, { latestSave?.invoke(it) }) }
    LaunchedEffect(saved) { pinch.savedChanged() }
    return pinch
}
