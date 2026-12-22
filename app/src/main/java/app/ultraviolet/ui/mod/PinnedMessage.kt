package app.ultraviolet.ui.mod

import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.ultraviolet.R
import app.ultraviolet.twitch.helix.PinnedChatMessage
import kotlinx.coroutines.delay
import app.ultraviolet.ui.common.epochMillis
import app.ultraviolet.ui.common.AppDropdownMenu
import app.ultraviolet.ui.common.AppMenuItem
import app.ultraviolet.ui.common.Leaving
import app.ultraviolet.ui.common.Motion

/** How long a message can be pinned for: Twitch allows 30 s to 30 min, or until the stream ends (null). */
val PIN_DURATIONS: List<Int?> = listOf(60, 5 * 60, 10 * 60, 30 * 60, null)

@Composable
private fun durationLabel(seconds: Int?): String = when {
    seconds == null -> stringResource(R.string.mod_pin_until_end)
    seconds < 60 -> pluralStringResource(R.plurals.mod_pin_seconds, seconds, seconds)
    else -> pluralStringResource(R.plurals.mod_pin_minutes, seconds / 60, seconds / 60)
}

/** Picks how long to pin a message (or how much longer to keep one pinned). */
@Composable
fun PinDurationDialog(title: String, onDismiss: () -> Unit, onPick: (Int?) -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column {
                Text(
                    stringResource(R.string.mod_pin_text),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(bottom = 8.dp),
                )
                PIN_DURATIONS.forEach { seconds ->
                    TextButton(onClick = { onPick(seconds) }, modifier = Modifier.fillMaxWidth()) {
                        Text(durationLabel(seconds), modifier = Modifier.fillMaxWidth())
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(android.R.string.cancel)) } },
    )
}

/**
 * The pinned message above the chat, for moderators: who wrote it, the text (tap to show all of it), how
 * long it stays, a menu to unpin it or keep it longer, and × to hide it from this moderator's view only.
 */
@Composable
fun PinnedMessageBanner(vm: ChannelModViewModel, modifier: Modifier = Modifier) {
    val pinned by vm.pinned.collectAsStateWithLifecycle()
    val hidden by vm.pinHidden.collectAsStateWithLifecycle()
    var extend by rememberSaveable { mutableStateOf(false) }
    Leaving(
        pinned.takeUnless { hidden },
        modifier,
        enter = fadeIn(Motion.enter()) + expandVertically(Motion.enter()),
        exit = fadeOut(Motion.exit()) + shrinkVertically(Motion.move()),
    ) { pin ->
        PinnedCard(pin, onUnpin = vm::unpin, onExtend = { extend = true }, onHide = vm::hidePin)
    }
    if (extend) {
        PinDurationDialog(
            title = stringResource(R.string.mod_pin_extend_title),
            onDismiss = { extend = false },
            onPick = { seconds -> extend = false; vm.extendPin(seconds) },
        )
    }
}

@Composable
private fun PinnedCard(pin: PinnedChatMessage, onUnpin: () -> Unit, onExtend: () -> Unit, onHide: () -> Unit) {
    var expanded by rememberSaveable(pin.messageId) { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(pin.messageId) {
        while (true) {
            now = System.currentTimeMillis()
            delay(1_000)
        }
    }
    val endsAt = epochMillis(pin.endsAt)
    Surface(
        color = MaterialTheme.colorScheme.secondaryContainer,
        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
        shape = RoundedCornerShape(14.dp),
        tonalElevation = 3.dp,
        shadowElevation = 4.dp,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp).clickable { expanded = !expanded },
    ) {
        Row(verticalAlignment = Alignment.Top, modifier = Modifier.padding(start = 12.dp, top = 8.dp, bottom = 8.dp)) {
            Icon(Icons.Default.PushPin, null, Modifier.padding(top = 2.dp).size(18.dp))
            Column(Modifier.weight(1f).padding(horizontal = 10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        pin.senderName.ifBlank { pin.senderLogin },
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    Text(
                        "  ·  " + if (endsAt == null) stringResource(R.string.mod_pin_until_end_short)
                        else stringResource(R.string.mod_pin_left, formatLeft(((endsAt - now) / 1000).coerceAtLeast(0))),
                        style = MaterialTheme.typography.labelSmall,
                        maxLines = 1,
                    )
                }
                Text(
                    pin.message?.text.orEmpty(),
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = if (expanded) Int.MAX_VALUE else 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (expanded && pin.pinnedByName.isNotBlank()) {
                    Text(
                        stringResource(R.string.mod_pinned_by, pin.pinnedByName),
                        style = MaterialTheme.typography.labelSmall,
                        modifier = Modifier.padding(top = 2.dp),
                    )
                }
            }
            Box {
                IconButton(onClick = { menu = true }, modifier = Modifier.size(36.dp)) {
                    Icon(Icons.Default.MoreVert, stringResource(R.string.mod_pin_options))
                }
                AppDropdownMenu(menu, onDismissRequest = { menu = false }) {
                    AppMenuItem(text = { Text(stringResource(R.string.mod_unpin)) }, onClick = { menu = false; onUnpin() })
                    AppMenuItem(text = { Text(stringResource(R.string.mod_pin_extend)) }, onClick = { menu = false; onExtend() })
                }
            }
            IconButton(onClick = onHide, modifier = Modifier.size(36.dp)) {
                Icon(Icons.Default.Close, stringResource(R.string.mod_pin_hide), Modifier.size(18.dp))
            }
        }
    }
}

private fun formatLeft(seconds: Long): String =
    if (seconds >= 60) "${seconds / 60}:${(seconds % 60).toString().padStart(2, '0')}" else "${seconds}s"
