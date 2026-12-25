package app.ultraviolet.ui.follow

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.ultraviolet.R
import app.ultraviolet.channels.ChannelGroup
import app.ultraviolet.channels.GroupList
import app.ultraviolet.channels.rememberChannelGroups
import app.ultraviolet.ui.common.Avatar
import app.ultraviolet.ui.common.CheckLine
import app.ultraviolet.ui.common.ConfirmDialog
import app.ultraviolet.ui.common.FullScreenDialog
import kotlinx.coroutines.launch

/** From a channel's menu: the groups it is in, to tick, and a new one for it. */
@Composable
fun GroupsOfChannelDialog(channel: ChannelRef, onDismiss: () -> Unit) {
    val store = rememberChannelGroups()
    val groups by store.groups.collectAsStateWithLifecycle(null)
    val scope = rememberCoroutineScope()
    val list = groups ?: return
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.channel_groups_for, channel.displayName)) },
        text = {
            Column {
                if (list.isEmpty()) {
                    Text(stringResource(R.string.channel_groups_note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                LazyColumn(Modifier.heightIn(max = 280.dp)) {
                    items(list, key = { it.id }) { g ->
                        CheckLine(g.name, channel.id in g.members, onChange = { on -> scope.launch { store.setMember(g.id, channel.id, on) } })
                    }
                }
                NewGroupField(list, onAdd = { name -> scope.launch { store.add(name, setOf(channel.id)) } }, Modifier.padding(top = 8.dp))
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.channel_groups_done)) } },
    )
}

/** All groups: adding, sorting, and (tapping one) its name and its channels, picked from [channels]. */
@Composable
fun ChannelGroupsDialog(channels: List<ChannelRef>, onDismiss: () -> Unit) {
    val store = rememberChannelGroups()
    val groups by store.groups.collectAsStateWithLifecycle(null)
    val scope = rememberCoroutineScope()
    var editing by rememberSaveable { mutableStateOf<String?>(null) }
    val list = groups ?: return
    val group = list.firstOrNull { it.id == editing }
    if (group != null) {
        // (Back and ✕ both lead to the list of groups first.)
        FullScreenDialog(group.name, onDismiss = { editing = null }, onBack = { editing = null }) {
            GroupEditor(
                group, list, channels,
                onRename = { scope.launch { store.rename(group.id, it) } },
                onMember = { id, on -> scope.launch { store.setMember(group.id, id, on) } },
                onDelete = { editing = null; scope.launch { store.delete(group.id) } },
            )
        }
        return
    }
    val known = remember(channels) { channels.mapTo(HashSet()) { it.id } }
    FullScreenDialog(stringResource(R.string.channel_groups_title), onDismiss) {
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp)) {
            item("note") {
                Text(stringResource(R.string.channel_groups_note), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            item("new") {
                NewGroupField(
                    list,
                    // Its channels are picked right after.
                    onAdd = { name -> scope.launch { store.add(name)?.let { editing = it } } },
                    Modifier.padding(vertical = 12.dp),
                )
            }
            itemsIndexed(list, key = { _, g -> g.id }) { i, g ->
                Row(
                    Modifier.fillMaxWidth().animateItem().clickable { editing = g.id }.heightIn(min = 56.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(g.name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        val count = g.members.count { it in known }
                        Text(
                            pluralStringResource(R.plurals.channel_groups_count, count, count),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    IconButton(onClick = { scope.launch { store.move(g.id, -1) } }, enabled = i > 0) {
                        Icon(Icons.Default.KeyboardArrowUp, stringResource(R.string.channel_groups_up, g.name))
                    }
                    IconButton(onClick = { scope.launch { store.move(g.id, 1) } }, enabled = i < list.lastIndex) {
                        Icon(Icons.Default.KeyboardArrowDown, stringResource(R.string.channel_groups_down, g.name))
                    }
                }
            }
        }
    }
}

@Composable
private fun NewGroupField(groups: List<ChannelGroup>, onAdd: (String) -> Unit, modifier: Modifier = Modifier) {
    var name by rememberSaveable { mutableStateOf("") }
    val full = groups.size >= GroupList.MAX
    val taken = GroupList.taken(groups, name)
    val ok = !full && !taken && GroupList.cleanName(name).isNotEmpty()
    val add = { if (ok) { onAdd(name); name = "" } }
    OutlinedTextField(
        value = name,
        onValueChange = { name = it.take(GroupList.MAX_NAME) },
        label = { Text(stringResource(R.string.channel_groups_name)) },
        singleLine = true,
        enabled = !full,
        isError = taken,
        supportingText = when {
            full -> ({ Text(stringResource(R.string.channel_groups_full)) })
            taken -> ({ Text(stringResource(R.string.channel_groups_taken)) })
            else -> null
        },
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(onDone = { add() }),
        trailingIcon = { IconButton(onClick = add, enabled = ok) { Icon(Icons.Default.Add, stringResource(R.string.channel_groups_add)) } },
        modifier = modifier.fillMaxWidth(),
    )
}

/** One group: its name (kept as it is typed), its channels among all of the user's, and deleting it. */
@Composable
private fun GroupEditor(
    group: ChannelGroup,
    groups: List<ChannelGroup>,
    channels: List<ChannelRef>,
    onRename: (String) -> Unit,
    onMember: (String, Boolean) -> Unit,
    onDelete: () -> Unit,
) {
    var name by rememberSaveable(group.id) { mutableStateOf(group.name) }
    var find by rememberSaveable(group.id) { mutableStateOf("") }
    var deleting by rememberSaveable { mutableStateOf(false) }
    val taken = GroupList.taken(groups, name, except = group.id)
    // The group's own channels first, as they were when it was opened: rows don't jump away under the finger.
    val sorted = remember(group.id, channels) {
        channels.sortedWith(compareBy({ it.id !in group.members }, { it.displayName.lowercase() }))
    }
    val shown = remember(sorted, find) {
        val f = find.trim()
        if (f.isEmpty()) sorted else sorted.filter { it.displayName.contains(f, ignoreCase = true) || it.login.contains(f, ignoreCase = true) }
    }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp)) {
        item("name") {
            OutlinedTextField(
                value = name,
                onValueChange = { name = it.take(GroupList.MAX_NAME); onRename(name) },
                label = { Text(stringResource(R.string.channel_groups_rename)) },
                singleLine = true,
                isError = taken,
                supportingText = if (taken) ({ Text(stringResource(R.string.channel_groups_taken)) }) else null,
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Done),
                modifier = Modifier.fillMaxWidth(),
            )
        }
        item("delete") {
            TextButton(onClick = { deleting = true }) {
                Icon(Icons.Default.Delete, null, Modifier.padding(end = 8.dp), tint = MaterialTheme.colorScheme.error)
                Text(stringResource(R.string.channel_groups_delete), color = MaterialTheme.colorScheme.error)
            }
        }
        item("find") {
            OutlinedTextField(
                value = find,
                onValueChange = { find = it },
                label = { Text(stringResource(R.string.channel_groups_find)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
            )
        }
        items(shown, key = { "member:" + it.id }) { c ->
            val on = c.id in group.members
            Row(
                Modifier.fillMaxWidth().toggleable(value = on, role = Role.Checkbox, onValueChange = { onMember(c.id, it) }).heightIn(min = 52.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Avatar(c.avatarUrl, 36.dp)
                Text(c.displayName, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f).padding(horizontal = 12.dp))
                Checkbox(checked = on, onCheckedChange = null)
            }
        }
    }
    if (deleting) {
        ConfirmDialog(
            title = stringResource(R.string.channel_groups_delete_title, group.name),
            text = stringResource(R.string.channel_groups_delete_text),
            confirmLabel = stringResource(R.string.channel_groups_delete),
            onConfirm = onDelete,
            onDismiss = { deleting = false },
        )
    }
}
