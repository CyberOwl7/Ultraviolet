package app.ultraviolet.ui.mod

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.ultraviolet.R
import app.ultraviolet.twitch.chat.ChatMessage
import app.ultraviolet.twitch.chat.durationText
import app.ultraviolet.twitch.moderation.Punishment
import app.ultraviolet.ui.channel.ChatModHooks
import app.ultraviolet.ui.common.relativeTime

// What a moderator does about one chat message: the buttons, the sheet a swipe to the left opens with them, and the
// list to take timeouts and bans back from.

/**
 * Delete, warn and ban, and timeouts by length, as buttons. On top of a message's menu and in [MessageActionsSheet].
 * On the user's own message only Delete: they can't warn or ban themselves. [onDone] runs first with each, to close what they are in. Warn, ban and a custom timeout ask for more before they act.
 */
@Composable
fun MessageActions(m: ChatMessage, mod: ChatModHooks, onDone: () -> Unit, modifier: Modifier = Modifier) {
    val mine = mod.isMine(m)
    Column(modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            val danger = MaterialTheme.colorScheme.error
            ActionTile(stringResource(R.string.delete), Icons.Default.Delete, Modifier.weight(1f), danger) { onDone(); mod.onDelete(m) }
            if (!mine) {
                ActionTile(stringResource(R.string.mod_warn_ellipsis), Icons.Default.Warning, Modifier.weight(1f)) { onDone(); mod.onWarn(m) }
                ActionTile(stringResource(R.string.mod_ban_ellipsis), Icons.Default.Block, Modifier.weight(1f), danger) { onDone(); mod.onBan(m) }
            }
        }
        if (mine) return@Column
        Text(
            stringResource(R.string.mod_timeout_for),
            Modifier.padding(start = 4.dp, top = 4.dp),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        // Three to a line, as above: room for the words in a menu, also in a bigger font. Null: any other length.
        (TIMEOUT_PRESETS + null).chunked(3).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                row.forEach { seconds ->
                    ActionTile(seconds?.let(::durationText) ?: stringResource(R.string.mod_timeout_custom), null, Modifier.weight(1f)) {
                        onDone()
                        if (seconds != null) mod.onTimeout(m, seconds) else mod.onCustomTimeout(m)
                    }
                }
            }
        }
    }
}

/** A button with its [icon], if any, over its [label]. */
@Composable
private fun ActionTile(label: String, icon: ImageVector?, modifier: Modifier, tint: Color = MaterialTheme.colorScheme.onSurface, onClick: () -> Unit) {
    Column(
        modifier
            .clip(MaterialTheme.shapes.medium)
            .background(MaterialTheme.colorScheme.surfaceContainerHighest)
            .clickable(role = Role.Button, onClick = onClick)
            .heightIn(min = 48.dp)
            .padding(vertical = 8.dp, horizontal = 2.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        icon?.let { Icon(it, null, Modifier.size(20.dp), tint = tint) }
        Text(label, color = tint, style = MaterialTheme.typography.labelLarge, maxLines = 1)
    }
}

/**
 * [MessageActions] for a message swiped to the left. A sheet, not buttons in the message's row: new messages move the
 * rows, and a button that moves away under the finger acts on someone else.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MessageActionsSheet(m: ChatMessage, mod: ChatModHooks, onDismiss: () -> Unit) {
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, bottom = 24.dp)) {
            Text(m.displayName, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Text(
                m.text,
                Modifier.padding(top = 2.dp, bottom = 14.dp),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 4,
                overflow = TextOverflow.Ellipsis,
            )
            MessageActions(m, mod, onDone = onDismiss, modifier = Modifier.fillMaxWidth())
        }
    }
}

/** The user's own timeouts and bans here that still last, newest first, each with its own Undo. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PunishmentsSheet(items: List<Punishment>, onUndo: (Punishment) -> Unit, onDismiss: () -> Unit) {
    val context = LocalContext.current
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Text(
            stringResource(R.string.mod_undo_title),
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.padding(horizontal = 16.dp),
        )
        LazyColumn(Modifier.fillMaxWidth().heightIn(min = 160.dp, max = 520.dp).padding(top = 8.dp)) {
            items(items, key = { it.userId }) { p ->
                Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(p.name, style = MaterialTheme.typography.bodyLarge)
                        val what = p.seconds?.let { stringResource(R.string.mod_undo_timeout, formatDuration(context, it)) } ?: stringResource(R.string.mod_undo_ban)
                        Text(
                            what + " · " + relativeTime(p.atMillis),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    TextButton(onClick = { onUndo(p) }) { Text(stringResource(R.string.undo)) }
                }
            }
        }
    }
}
