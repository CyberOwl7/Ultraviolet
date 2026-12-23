package app.ultraviolet.ui.common

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.ultraviolet.R
import app.ultraviolet.twitch.helix.BadgeSet
import app.ultraviolet.ui.theme.LiveRed

/** Chat badges as chat looks them up: "set/version" -> picture; a later set (the channel's own) replaces an earlier one. */
fun List<BadgeSet>.pictures(): Map<String, String> =
    flatMap { set -> set.versions.map { "${set.setId}/${it.id}" to it.imageUrl2x } }.toMap()

/** Behind a badge that sits on a picture (viewers, uptime), so it reads on any of them. */
val BadgeShade = Color.Black.copy(alpha = 0.7f)

/** A short label on a picture or beside a name: [content] on [background]. */
@Composable
fun LabelBadge(text: String, background: Color, modifier: Modifier = Modifier, content: Color = Color.White) {
    Text(
        text,
        color = content,
        style = MaterialTheme.typography.labelSmall,
        fontWeight = FontWeight.Bold,
        maxLines = 1,
        modifier = modifier.clip(RoundedCornerShape(6.dp)).background(background).padding(horizontal = 7.dp, vertical = 2.dp),
    )
}

/** LIVE, the same red label everywhere. */
@Composable
fun LiveBadge(modifier: Modifier = Modifier) = LabelBadge(stringResource(R.string.live), LiveRed, modifier)
