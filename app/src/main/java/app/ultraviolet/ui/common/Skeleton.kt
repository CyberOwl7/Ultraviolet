package app.ultraviolet.ui.common

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp

// Grey shapes where a list's first content is about to be, so a page has its layout from the start instead of being
// empty and then jumping.

/** Placeholders for a grid of stream cards (StreamCard) while its first page loads. */
fun LazyGridScope.streamPlaceholders(count: Int = 6) = items(count, key = { "placeholder:$it" }, contentType = { "placeholder" }) { StreamPlaceholder() }

/** Placeholders for a list of channels ([ChannelRow]). */
fun LazyGridScope.channelPlaceholders(count: Int = 8) = wideItems(List(count) { it }, key = { "placeholder:$it" }) { ChannelPlaceholder() }

@Composable
private fun StreamPlaceholder() {
    Pulsing {
        Block(Modifier.fillMaxWidth().aspectRatio(16f / 9f), RoundedCornerShape(16.dp))
        Block(Modifier.padding(start = 4.dp, top = 14.dp).fillMaxWidth(0.4f).height(14.dp))
        Block(Modifier.padding(start = 4.dp, top = 10.dp).fillMaxWidth(0.85f).height(12.dp))
        Block(Modifier.padding(start = 4.dp, top = 10.dp, bottom = 12.dp).fillMaxWidth(0.3f).height(12.dp))
    }
}

@Composable
private fun ChannelPlaceholder() {
    Pulsing {
        Row(Modifier.fillMaxWidth().padding(4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Block(Modifier.size(40.dp), CircleShape)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Block(Modifier.fillMaxWidth(0.4f).height(14.dp))
                Block(Modifier.fillMaxWidth(0.65f).height(10.dp))
            }
        }
    }
}

/** Fades slowly back and forth (still with animations off); nothing in it is read out. */
@Composable
private fun Pulsing(content: @Composable () -> Unit) {
    val alpha by rememberInfiniteTransition(label = "placeholder")
        .animateFloat(1f, 0.45f, infiniteRepeatable(tween(900), RepeatMode.Reverse), label = "placeholderAlpha")
    // Read while drawing only: the pulse doesn't recompose or lay anything out.
    Column(Modifier.graphicsLayer { this.alpha = alpha }.clearAndSetSemantics {}) { content() }
}

@Composable
private fun Block(modifier: Modifier, shape: Shape = CircleShape) {
    Box(modifier.clip(shape).background(MaterialTheme.colorScheme.surfaceContainerHigh))
}
