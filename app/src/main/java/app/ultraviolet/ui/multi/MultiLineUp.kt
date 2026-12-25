package app.ultraviolet.ui.multi

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.ultraviolet.R
import app.ultraviolet.playback.StreamLevel
import app.ultraviolet.playback.VolumeScale
import app.ultraviolet.twitch.playback.StreamLineUp
import kotlin.math.abs
import kotlin.math.roundToInt

/** Under the multi-view's bar while the streams are lined up: what the tiles' − and + are for, and the way out. */
@Composable
internal fun LinedUpBar(onOff: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.secondaryContainer).padding(start = 16.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Default.Sync, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSecondaryContainer)
        Text(
            stringResource(R.string.multi_lined_up),
            color = MaterialTheme.colorScheme.onSecondaryContainer,
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.weight(1f).padding(horizontal = 10.dp, vertical = 6.dp),
        )
        TextButton(onClick = onOff) { Text(stringResource(R.string.multi_line_up_off)) }
    }
}

/** How much later than the others [channel]'s stream plays ([delayMs]), and half a second earlier or later. */
@Composable
internal fun DelayPill(channel: String, delayMs: Long, onNudge: (Long) -> Unit) {
    Row(
        Modifier.clip(RoundedCornerShape(16.dp)).background(Color.Black.copy(alpha = 0.6f)),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Step(Icons.Default.Remove, stringResource(R.string.multi_play_earlier, channel), delayMs > -StreamLineUp.MAX_DELAY_MS) { onNudge(-StreamLineUp.STEP_MS) }
        Text(
            if (abs(delayMs) < 50) stringResource(R.string.multi_delay_none) else stringResource(R.string.multi_delay, delayMs / 1000.0),
            color = Color.White,
            style = MaterialTheme.typography.labelMedium,
            textAlign = TextAlign.Center,
            maxLines = 1,
            modifier = Modifier.widthIn(min = 42.dp),
        )
        Step(Icons.Default.Add, stringResource(R.string.multi_play_later, channel), delayMs < StreamLineUp.MAX_DELAY_MS) { onNudge(StreamLineUp.STEP_MS) }
    }
}

@Composable
private fun Step(icon: ImageVector, label: String, enabled: Boolean, onClick: () -> Unit) {
    Box(Modifier.size(width = 40.dp, height = 32.dp).clickable(enabled = enabled, onClick = onClick), contentAlignment = Alignment.Center) {
        Icon(icon, label, Modifier.size(18.dp), tint = Color.White.copy(alpha = if (enabled) 1f else 0.4f))
    }
}

/** The channel's volume at the top of its tile's menu, over 100% too; kept for it (ChannelPlayback). */
@Composable
internal fun TileVolume(vm: MultiViewModel, login: String) {
    val level = vm.level(login) ?: return
    val player = vm.player(login) ?: return
    val now by level.level.collectAsStateWithLifecycle()
    val label = stringResource(R.string.volume)
    Row(Modifier.width(TILE_VOLUME_WIDTH).padding(start = 18.dp, end = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.AutoMirrored.Filled.VolumeUp, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Slider(
            value = VolumeScale.position(now),
            onValueChange = { level.hear(player, VolumeScale.level(it).coerceAtLeast(StreamLevel.MIN)) },
            onValueChangeFinished = { vm.saveVolume(login, level.level.value) },
            modifier = Modifier.weight(1f).padding(horizontal = 10.dp).semantics { contentDescription = label },
        )
        Text("${(now * 100).roundToInt()}%", style = MaterialTheme.typography.labelMedium, textAlign = TextAlign.End, modifier = Modifier.width(40.dp))
    }
}

private val TILE_VOLUME_WIDTH = 260.dp
