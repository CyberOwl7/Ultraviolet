package app.ultraviolet.ui.common

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

/**
 * A bar filled up to [progress] (0 to 1), as wide as its place: votes, drops, downloads. Without the dot Material puts
 * at the end, which looks like a stray mark on a bar this thin.
 */
@Composable
fun ProgressBar(progress: () -> Float, modifier: Modifier = Modifier, color: Color = MaterialTheme.colorScheme.primary, height: Dp = 4.dp) =
    LinearProgressIndicator(
        progress = progress,
        modifier = modifier.fillMaxWidth().height(height),
        color = color,
        trackColor = color.copy(alpha = 0.24f),
        drawStopIndicator = {},
    )

/** One choice of a poll or prediction: its name (ticked and bold if it [won]), its [numbers], and its [part] of the [total] as a bar. */
@Composable
fun VoteRow(
    name: String,
    part: Long,
    total: Long,
    won: Boolean,
    color: Color = MaterialTheme.colorScheme.primary,
    style: TextStyle = LocalTextStyle.current,
    numbers: @Composable (percent: Int) -> String,
) {
    val share = if (total <= 0) 0.0 else part.toDouble() / total
    Column(Modifier.padding(vertical = 2.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                if (won) "✓ $name" else name,
                style = style,
                fontWeight = if (won) FontWeight.Bold else null,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f).padding(end = 8.dp),
            )
            Text(numbers(if (total <= 0) 0 else (part * 100.0 / total).roundToInt()), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        val shown by animateFloatAsState(share.toFloat().coerceIn(0f, 1f), Motion.move(), label = "share")
        ProgressBar({ shown }, Modifier.padding(top = 1.dp), color)
    }
}
