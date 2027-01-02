package app.ultraviolet.ui.settings

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.InputChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.ultraviolet.ui.common.AppDropdownMenu
import app.ultraviolet.ui.common.ChipRow
import app.ultraviolet.ui.common.ChoiceMenuItem
import app.ultraviolet.ui.common.MenuValue

// The rows every settings page (and the Drops window) is made of, so names, summaries, headings and paddings look the
// same everywhere. New settings use these instead of their own Text and Row.

/** The heading over a group of settings. */
@Composable
internal fun Heading(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 4.dp).searchTarget(text).semantics { heading() },
    )
}

/** A setting's name and what it does. */
@Composable
internal fun SettingText(title: String, summary: String?, modifier: Modifier = Modifier) {
    Column(modifier.searchTarget(title)) {
        Text(title, style = MaterialTheme.typography.titleMedium)
        if (summary != null) {
            Text(
                summary,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 2.dp),
            )
        }
    }
}

/** A setting's name and summary over controls of their own: [ChipChoices], a list, a slider. */
@Composable
internal fun Label(title: String, summary: String? = null) =
    SettingText(title, summary, Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 4.dp))

/** Small text under a setting that explains it, or ([error]) says what's wrong with it. */
@Composable
internal fun Hint(text: String, error: Boolean = false) {
    Text(
        text,
        style = MaterialTheme.typography.bodySmall,
        color = if (error) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
    )
}

/** A setting that is on or off; a tap anywhere on the row switches it. */
@Composable
internal fun SwitchRow(title: String, summary: String?, checked: Boolean, onChange: (Boolean) -> Unit) =
    SwitchRow(title, summary, checked, enabled = true, onChange)

/** [SwitchRow] that is grayed out while not [enabled]: another setting decides it then. */
@Composable
internal fun SwitchRow(title: String, summary: String?, checked: Boolean, enabled: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth()
            .toggleable(value = checked, enabled = enabled, role = Role.Switch, onValueChange = onChange)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SettingText(title, summary, Modifier.weight(1f))
        Spacer(Modifier.width(12.dp))
        // Grayed out but on still has to look on: Material's own colours for it are those of a switch that is off.
        val colors = MaterialTheme.colorScheme
        Switch(
            checked = checked, onCheckedChange = null, enabled = enabled,
            colors = SwitchDefaults.colors(disabledCheckedTrackColor = colors.primary.copy(alpha = 0.5f), disabledCheckedThumbColor = colors.onPrimary),
        )
    }
}

/** A setting with a list of choices: its name and summary, the current choice; tap for the list. */
@Composable
internal fun <T> PickRow(title: String, summary: String?, current: T, options: List<Pair<T, String>>, onChoose: (T) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Row(
        Modifier.fillMaxWidth().clickable(role = Role.DropdownList) { open = true }.padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SettingText(title, summary, Modifier.weight(1f))
        Spacer(Modifier.width(12.dp))
        Box {
            // A long choice wraps rather than squeezing the setting's name.
            MenuValue(options.firstOrNull { it.first == current }?.second.orEmpty(), open, Modifier.widthIn(max = 180.dp))
            // The menu opens at what it's placed in: a strip without width at the pill's end keeps it under the arrow.
            Box(Modifier.matchParentSize(), contentAlignment = Alignment.TopEnd) {
                Box(Modifier.fillMaxHeight()) {
                    AppDropdownMenu(open, onDismissRequest = { open = false }) {
                        options.forEach { (value, label) ->
                            ChoiceMenuItem(label, value == current, onClick = { open = false; onChoose(value) })
                        }
                    }
                }
            }
        }
    }
}

/** [PickRow] with each option labelled by [label]. */
@Composable
internal fun <T> ChoiceMenuRow(
    @StringRes title: Int,
    current: T,
    options: List<T>,
    label: @Composable (T) -> String,
    onChoose: (T) -> Unit,
    @StringRes summary: Int? = null,
) = PickRow(stringResource(title), summary?.let { stringResource(it) }, current, options.map { it to label(it) }, onChoose)

/** [PickRow] with each option's name a string resource. */
@Composable
internal fun <T> ChoiceRow(
    @StringRes title: Int,
    current: T,
    options: List<T>,
    label: (T) -> Int,
    onChoose: (T) -> Unit,
    @StringRes summary: Int? = null,
) = ChoiceMenuRow(title, current, options, { stringResource(label(it)) }, onChoose, summary)

/** [this] with [value] in it: an odd one stored by an older version or a backup still shows among a menu's choices. */
internal fun List<Int>.including(value: Int): List<Int> = if (value in this) this else (this + value).sorted()

/** A box for a list the user types, one entry per line (saved with [SaveTyped]), at most [max] characters. */
@Composable
internal fun LinesBox(label: String, value: String, max: Int = 2_000, onChange: (String) -> Unit) {
    OutlinedTextField(
        value, { onChange(it.take(max)) },
        label = { Text(label) },
        minLines = 2,
        maxLines = 6,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp).searchTarget(label),
    )
}

/** Things picked by the user as chips; tapping one takes it off ([removeLabel] says so to screen readers). */
@Composable
internal fun <T> RemovableChips(items: List<T>, name: (T) -> String, @StringRes removeLabel: Int, onRemove: (T) -> Unit) {
    ChipRow(Modifier.padding(horizontal = 16.dp)) {
        items.forEach { item ->
            InputChip(
                selected = false,
                onClick = { onRemove(item) },
                label = { Text(name(item)) },
                trailingIcon = { Icon(Icons.Default.Close, stringResource(removeLabel, name(item)), Modifier.size(16.dp)) },
            )
        }
    }
}

/** Rows that belong together on one card, on the main list. */
@Composable
internal fun SettingsCard(modifier: Modifier = Modifier, color: Color = MaterialTheme.colorScheme.surfaceContainer, content: @Composable ColumnScope.() -> Unit) {
    Surface(modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp), shape = MaterialTheme.shapes.large, color = color) {
        Column(content = content)
    }
}

/** A row that opens a page, with an arrow; [icon] in front where the list has icons. */
@Composable
internal fun LinkRow(title: String, summary: String, icon: ImageVector? = null, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick).padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            Box(Modifier.padding(end = 16.dp).size(38.dp).clip(CircleShape).background(MaterialTheme.colorScheme.secondaryContainer), contentAlignment = Alignment.Center) {
                Icon(icon, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSecondaryContainer)
            }
        }
        SettingText(title, summary, Modifier.weight(1f))
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, Modifier.padding(start = 8.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** One channel of a list kept in Settings, with a ✕ that takes it off ([removeLabel] says so to screen readers). */
@Composable
internal fun ListedChannelRow(icon: ImageVector, name: String, removeLabel: String, tint: Color = MaterialTheme.colorScheme.onSurfaceVariant, onRemove: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, tint = tint)
        Text(
            name,
            style = MaterialTheme.typography.bodyLarge,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f).padding(horizontal = 16.dp),
        )
        IconButton(onClick = onRemove) { Icon(Icons.Default.Close, removeLabel) }
    }
}
