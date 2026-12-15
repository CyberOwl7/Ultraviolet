package app.ultraviolet.emotes

import android.os.Build
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import app.ultraviolet.twitch.emotes.Emote
import coil3.compose.AsyncImage

/**
 * Android animates WebP only from 9 (API 28) on (Coil's AnimatedImageDecoder); older versions use Coil's GIF
 * decoder, so they get the GIF versions of animated third-party emotes.
 */
val animatesWebp: Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.P

/** The smallest emote image scale (1x is 28-32 px high) that is sharp at [heightPx]. */
fun emoteScale(heightPx: Float): Int = when {
    heightPx > 64f -> 3
    heightPx > 32f -> 2
    else -> 1
}

/** [emote] at [height], as wide as its aspect ratio needs (up to [maxWidth] when given). */
@Composable
fun EmoteImage(emote: Emote, height: Dp, modifier: Modifier = Modifier, maxWidth: Dp = height * 4) {
    val scale = emoteScale(with(LocalDensity.current) { height.toPx() })
    AsyncImage(
        model = emote.url(scale, gif = !animatesWebp),
        contentDescription = emote.name,
        contentScale = ContentScale.Fit,
        modifier = modifier.height(height).width(minOf(height * emote.aspectRatio, maxWidth)),
    )
}
