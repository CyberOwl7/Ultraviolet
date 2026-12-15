package app.ultraviolet.ui.channel

import androidx.compose.foundation.layout.Row
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow

/**
 * "Game  ·  1.3K viewers  ·  6:31" on one line. A long game name is cut short ("…") so the stats after it (viewers,
 * uptime) always show; as one text, the end of the line was what got cut.
 */
@Composable
fun GameAndStats(game: String, stats: List<String>, style: TextStyle, color: Color, modifier: Modifier = Modifier) {
    val rest = stats.filter { it.isNotBlank() }.joinToString(SEPARATOR)
    Row(modifier) {
        if (game.isNotBlank()) {
            // Measured after the stats (weighted), so it gets what they leave.
            Text(game, Modifier.weight(1f, fill = false), color = color, style = style, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (rest.isNotEmpty()) {
            Text(
                if (game.isBlank()) rest else SEPARATOR + rest,
                color = color, style = style, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

private const val SEPARATOR = "  ·  "
