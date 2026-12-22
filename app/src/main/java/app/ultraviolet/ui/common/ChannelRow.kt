package app.ultraviolet.ui.common

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.ultraviolet.R
import coil3.compose.AsyncImage

/** The title over a part of a page (Browse, Following), with a line under it that explains it. */
@Composable
fun SectionTitle(title: String, modifier: Modifier = Modifier, subtitle: String? = null) {
    Column(modifier) {
        Text(title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
        subtitle?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
    }
}

/** A channel's round picture; a plain circle until (or without) one. */
@Composable
fun Avatar(url: String?, size: Dp, modifier: Modifier = Modifier) {
    AsyncImage(
        model = rememberCrossfadeImage(url?.ifBlank { null }),
        contentDescription = null,
        contentScale = ContentScale.Crop,
        modifier = modifier.size(size).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceContainerHighest),
    )
}

/**
 * A row's clickable shape in a list without lines between its rows: rounded, with a little room around the content, so
 * the press highlight goes around the picture instead of cutting along it.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun Modifier.listRow(onClick: () -> Unit, onLongClick: (() -> Unit)? = null): Modifier =
    fillMaxWidth()
        .clip(RoundedCornerShape(24.dp))
        .combinedClickable(
            onClick = onClick,
            onLongClickLabel = if (onLongClick != null) stringResource(R.string.menu) else null,
            onLongClick = onLongClick,
        )
        .padding(4.dp)

/**
 * A channel in a list: picture, [name] with its [badges], one [line] about it, more under that ([below]) and buttons
 * at the end ([trailing]).
 */
@Composable
fun ChannelRow(
    name: String,
    line: String?,
    avatarUrl: String?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    onLongClick: (() -> Unit)? = null,
    badges: @Composable RowScope.() -> Unit = {},
    below: @Composable ColumnScope.() -> Unit = {},
    trailing: @Composable RowScope.() -> Unit = {},
) {
    Row(modifier.listRow(onClick, onLongClick), verticalAlignment = Alignment.CenterVertically) {
        Avatar(avatarUrl, 40.dp)
        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                badges()
            }
            if (!line.isNullOrEmpty()) {
                Text(line, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            below()
        }
        trailing()
    }
}
