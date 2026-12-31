package app.ultraviolet.ui.newyear

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onPlaced

/**
 * The video pictures on screen, which the New Year effect stays clear of. Only looked up while it draws: the rest of
 * the year a picture that moves costs nothing here.
 */
object Pictures {
    private val shown = mutableSetOf<Picture>()

    internal class Picture {
        var coordinates: LayoutCoordinates? = null
        var within: (Rect) -> Rect = { it }
    }

    internal fun add(picture: Picture) { shown += picture }
    internal fun remove(picture: Picture) { shown -= picture }

    /** Where they are in the window right now. */
    fun bounds(): List<Rect> = shown.mapNotNull { p ->
        p.coordinates?.takeIf { it.isAttached }?.boundsInWindow()?.let(p.within)?.takeUnless { it.isEmpty }
    }
}

/** A video plays here; [within] says which part of the frame is picture (the rest is black bars). */
@Composable
fun Modifier.videoPicture(within: (Rect) -> Rect = { it }): Modifier {
    val picture = remember { Pictures.Picture() }
    val latest by rememberUpdatedState(within)
    DisposableEffect(picture) {
        picture.within = { latest(it) }
        Pictures.add(picture)
        onDispose { Pictures.remove(picture) }
    }
    return onPlaced { picture.coordinates = it }
}
