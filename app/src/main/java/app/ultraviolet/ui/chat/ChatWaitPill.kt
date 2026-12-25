package app.ultraviolet.ui.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.HourglassEmpty
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.ultraviolet.R
import app.ultraviolet.ui.common.Leaving

/** Over the chat while it waits for the video ([waitMs] > 0, see ChatDelays): by how much, and a way out ([onShowNow]). */
@Composable
fun ChatWaitPill(waitMs: Long, onShowNow: () -> Unit) {
    Leaving(waitMs.takeIf { it > 0 }) { ms ->
        Row(
            Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.secondaryContainer).padding(start = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val color = MaterialTheme.colorScheme.onSecondaryContainer
            Icon(Icons.Outlined.HourglassEmpty, null, Modifier.padding(end = 6.dp).size(16.dp), tint = color)
            Text(
                stringResource(R.string.chat_waits, ((ms + 500) / 1_000).toInt()),
                style = MaterialTheme.typography.labelMedium,
                color = color,
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = onShowNow, contentPadding = PaddingValues(horizontal = 12.dp), modifier = Modifier.heightIn(min = 36.dp)) {
                Text(stringResource(R.string.chat_waits_show_now), style = MaterialTheme.typography.labelMedium)
            }
        }
    }
}
