package app.ultraviolet.ui.live

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CardGiftcard
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.ultraviolet.R

/** In the points row while a bonus chest waits; tap: claim it with Twitch's own button (when that page is available). [iconOnly]: the row is short of room. */
@Composable
fun BonusReadyChip(onClaimOnPage: (() -> Unit)?, iconOnly: Boolean = false) {
    val label = stringResource(R.string.live_extras_bonus_ready)
    if (iconOnly) {
        IconButton(onClick = { onClaimOnPage?.invoke() }, enabled = onClaimOnPage != null, modifier = Modifier.size(36.dp)) {
            Icon(Icons.Default.CardGiftcard, label, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.tertiary)
        }
    } else if (onClaimOnPage != null) {
        TextButton(onClick = onClaimOnPage) {
            Icon(Icons.Default.CardGiftcard, null, Modifier.size(14.dp))
            Text(" $label", style = MaterialTheme.typography.labelMedium)
        }
    } else {
        Row(Modifier.padding(end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Default.CardGiftcard, null, Modifier.size(14.dp), tint = MaterialTheme.colorScheme.tertiary)
            Text(" $label", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.tertiary)
        }
    }
}
