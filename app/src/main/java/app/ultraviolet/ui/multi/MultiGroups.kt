package app.ultraviolet.ui.multi

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CenterFocusStrong
import androidx.compose.material.icons.filled.BookmarkAdd
import androidx.compose.material.icons.filled.Bookmarks
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.ultraviolet.R
import app.ultraviolet.multi.MultiGroup
import app.ultraviolet.multi.MultiStreams
import app.ultraviolet.multi.MultiViewSetup
import app.ultraviolet.ui.common.AppDropdownMenu
import app.ultraviolet.ui.common.ChoiceMenuItem
import app.ultraviolet.ui.common.MenuEntry

/** The multi-view bar's ⋮: saved groups, lining the streams up, and [onReset] where the bar has no room for it. */
@Composable
internal fun MultiMenuButton(
    streams: Int,
    linedUp: Boolean,
    focus: Boolean,
    hasGroups: Boolean,
    onSaveGroup: () -> Unit,
    onGroups: () -> Unit,
    onLineUp: () -> Unit,
    onFocus: () -> Unit,
    onReset: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { open = true }, modifier = modifier) { Icon(Icons.Default.MoreVert, stringResource(R.string.multi_more)) }
        AppDropdownMenu(open, onDismissRequest = { open = false }, fromEdge = 4.dp) {
            if (streams > 1) {
                ChoiceMenuItem(stringResource(R.string.multi_line_up), linedUp, icon = Icons.Default.Sync, onClick = { open = false; onLineUp() })
            } else {
                MenuEntry(R.string.multi_line_up, Icons.Default.Sync, enabled = false) {}
            }
            ChoiceMenuItem(stringResource(R.string.focus_mode), focus, icon = Icons.Default.CenterFocusStrong, onClick = { open = false; onFocus() })
            MenuEntry(R.string.multi_group_save, Icons.Default.BookmarkAdd, enabled = streams > 0) { open = false; onSaveGroup() }
            MenuEntry(R.string.multi_groups, Icons.Default.Bookmarks, enabled = hasGroups) { open = false; onGroups() }
            if (onReset != null) MenuEntry(R.string.multi_reset, Icons.Default.RestartAlt, enabled = streams > 0) { open = false; onReset() }
        }
    }
}

/** Names what is on screen, to open it again later; the name of a group with these streams, or theirs, to start with. */
@Composable
internal fun SaveGroupDialog(setup: MultiViewSetup, names: List<String>, groups: List<MultiGroup>, onSave: (String) -> Unit, onDismiss: () -> Unit) {
    val same = groups.firstOrNull { it.setup.logins.toSet() == setup.logins.toSet() }
    var name by rememberSaveable { mutableStateOf((same?.name ?: names.joinToString(" + ")).take(MultiStreams.MAX_NAME)) }
    val save = {
        onSave(name)
        onDismiss()
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.multi_group_save)) },
        text = {
            Column {
                Text(stringResource(R.string.multi_groups_explained))
                val replaces = groups.any { it.name.equals(name.trim(), ignoreCase = true) }
                OutlinedTextField(
                    name,
                    { name = it.take(MultiStreams.MAX_NAME) },
                    label = { Text(stringResource(R.string.multi_group_name)) },
                    singleLine = true,
                    supportingText = if (replaces) ({ Text(stringResource(R.string.multi_group_replaces)) }) else null,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { if (name.isNotBlank()) save() }),
                    modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
                )
            }
        },
        confirmButton = { TextButton(onClick = save, enabled = name.isNotBlank()) { Text(stringResource(R.string.save)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

@Composable
internal fun GroupsDialog(vm: MultiViewModel, groups: List<MultiGroup>, onDismiss: () -> Unit) {
    // The last one deleted: nothing left to show (its undo is under the bar).
    LaunchedEffect(groups.isEmpty()) { if (groups.isEmpty()) onDismiss() }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.multi_groups)) },
        text = { GroupList(vm, groups, Modifier.heightIn(max = 400.dp).verticalScroll(rememberScrollState()), onOpened = onDismiss) },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.close)) } },
    )
}

/** The saved groups, each with its channels and how many of them are live; a tap opens one. */
@Composable
internal fun GroupList(vm: MultiViewModel, groups: List<MultiGroup>, modifier: Modifier = Modifier, title: Boolean = false, onOpened: () -> Unit = {}) {
    val live by vm.live.collectAsStateWithLifecycle()
    LaunchedEffect(groups.size) { vm.lookUpGroups() }
    Surface(modifier.fillMaxWidth(), color = if (title) MaterialTheme.colorScheme.surfaceContainer else MaterialTheme.colorScheme.surfaceContainerHigh, shape = MaterialTheme.shapes.large) {
        Column(Modifier.padding(vertical = if (title) 8.dp else 0.dp)) {
            if (title) {
                Text(
                    stringResource(R.string.multi_groups),
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                )
            }
            groups.forEach { group ->
                Row(
                    Modifier.fillMaxWidth().clickable { vm.openGroup(group); onOpened() }.padding(start = if (title) 16.dp else 0.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(group.name, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        val channels = group.setup.logins.joinToString(", ")
                        Text(
                            // How many are live first: the channels' names may be cut off.
                            live?.let { l -> stringResource(R.string.multi_group_live, group.setup.logins.count { it in l }, group.setup.logins.size) + " · " + channels } ?: channels,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    IconButton(onClick = { vm.deleteGroup(group) }) {
                        Icon(Icons.Default.Delete, stringResource(R.string.multi_group_delete, group.name), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }
}
