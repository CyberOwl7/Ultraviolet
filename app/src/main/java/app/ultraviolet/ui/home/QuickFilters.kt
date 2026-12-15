package app.ultraviolet.ui.home

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.FilterChip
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import app.ultraviolet.R

/**
 * Browse's quick filters: tags one tap away under the search box (the same live tag search as a tapped tag). The
 * list is the user's: it starts with [DEFAULTS], and tags can be added, removed or the defaults brought back. Pure.
 */
object QuickFilters {
    val DEFAULTS = listOf("English", "FirstPlaythrough", "Speedrun", "Blind", "Chill", "Competitive")
    const val MAX = 30
    private const val MAX_LENGTH = 25

    /** The stored list ("\n"-separated, in the user's order); [DEFAULTS] while nothing is stored. */
    fun parse(raw: String?): List<String> = raw?.split('\n')?.mapNotNull(::clean)?.distinctBy { it.lowercase() } ?: DEFAULTS

    fun encode(list: List<String>): String = list.joinToString("\n")

    /**
     * A tag as Twitch writes them (letters and digits, up to 25): "#first playthrough" -> "firstplaythrough"
     * keeps the user's case; null when nothing is left.
     */
    fun clean(tag: String): String? = tag.trim().removePrefix("#").filter { it.isLetterOrDigit() }.take(MAX_LENGTH).ifEmpty { null }

    /** [list] with [tag] at the end, unless it is there already (any case) or the list is full. */
    fun add(list: List<String>, tag: String): List<String> {
        val t = clean(tag) ?: return list
        if (list.size >= MAX || list.any { it.equals(t, ignoreCase = true) }) return list
        return list + t
    }

    fun remove(list: List<String>, tag: String): List<String> = list.filterNot { it.equals(tag, ignoreCase = true) }
}

/** The quick filter chips; the picked one is the tag being searched (tap again to clear). */
@Composable
fun QuickFilterRow(
    filters: List<String>,
    activeTag: String?,
    onPick: (String) -> Unit,
    onClear: () -> Unit,
    onEdit: () -> Unit,
    modifier: Modifier = Modifier,
) {
    LazyRow(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        items(filters, key = { it.lowercase() }) { tag ->
            val on = activeTag.equals(tag, ignoreCase = true)
            FilterChip(selected = on, onClick = { if (on) onClear() else onPick(tag) }, label = { Text(tag) })
        }
        item(key = "edit") {
            AssistChip(
                onClick = onEdit,
                label = { Text(stringResource(R.string.quick_filters_edit)) },
                leadingIcon = { Icon(Icons.Default.Tune, null, Modifier.size(18.dp)) },
            )
        }
    }
}

/** Adding, removing and resetting the quick filters. */
@Composable
fun QuickFiltersDialog(
    filters: List<String>,
    onAdd: (String) -> Unit,
    onRemove: (String) -> Unit,
    onReset: () -> Unit,
    onDismiss: () -> Unit,
) {
    var text by remember { mutableStateOf("") }
    val add = { if (QuickFilters.clean(text) != null) { onAdd(text); text = "" } }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.quick_filters_title)) },
        text = {
            Column {
                Text(stringResource(R.string.quick_filters_note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it.take(40) },
                    label = { Text(stringResource(R.string.quick_filters_add_hint)) },
                    singleLine = true,
                    enabled = filters.size < QuickFilters.MAX,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { add() }),
                    trailingIcon = {
                        IconButton(onClick = add, enabled = QuickFilters.clean(text) != null) { Icon(Icons.Default.Add, stringResource(R.string.quick_filters_add)) }
                    },
                    modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                )
                LazyColumn(Modifier.heightIn(max = 280.dp)) {
                    items(filters, key = { it.lowercase() }) { tag ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(tag, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                            IconButton(onClick = { onRemove(tag) }) { Icon(Icons.Default.Close, stringResource(R.string.quick_filters_remove, tag)) }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.quick_filters_done)) } },
        dismissButton = { TextButton(onClick = onReset) { Text(stringResource(R.string.quick_filters_reset)) } },
    )
}
