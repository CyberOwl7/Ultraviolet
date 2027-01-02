package app.ultraviolet.ui.common

import androidx.annotation.StringRes
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp

/**
 * The app's dropdown menu: a rounded panel in the theme's raised surface with a hairline edge and a soft shadow
 * (Material's default is a nearly square box), items as rounded rows inside it ([AppMenuItem]). For a button at the
 * screen's right edge, [fromEdge] keeps the menu that far from it. [scrollState]: where a long menu starts.
 */
@Composable
fun AppDropdownMenu(
    expanded: Boolean,
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    fromEdge: Dp = 0.dp,
    scrollState: ScrollState = rememberScrollState(),
    content: @Composable ColumnScope.() -> Unit,
) = DropdownMenu(
    expanded = expanded,
    onDismissRequest = onDismissRequest,
    modifier = modifier.widthIn(min = 180.dp),
    offset = DpOffset(-fromEdge, 0.dp),
    scrollState = scrollState,
    shape = MaterialTheme.shapes.large,
    containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
    tonalElevation = 0.dp,
    shadowElevation = 10.dp,
    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    content = content,
)

/** Tells [onOpen] whether a menu is [open], also when its button goes: what the menu is part of stays meanwhile. */
@Composable
fun WhileOpen(open: Boolean, onOpen: (Boolean) -> Unit) {
    if (open) {
        DisposableEffect(Unit) {
            onOpen(true)
            onDispose { onOpen(false) }
        }
    }
}

/** One row of an [AppDropdownMenu]: inset from the edges and rounded, so its press highlight is a pill, not a bar. */
@Composable
fun AppMenuItem(
    text: @Composable () -> Unit,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    leadingIcon: (@Composable () -> Unit)? = null,
    trailingIcon: (@Composable () -> Unit)? = null,
    enabled: Boolean = true,
) = DropdownMenuItem(
    text = text,
    onClick = onClick,
    modifier = Modifier.padding(horizontal = 6.dp).clip(MaterialTheme.shapes.small).then(modifier),
    leadingIcon = leadingIcon,
    trailingIcon = trailingIcon,
    enabled = enabled,
)

/** [AppMenuItem] for a plain action: its name with an icon in front. */
@Composable
fun MenuEntry(@StringRes label: Int, icon: ImageVector, enabled: Boolean = true, onClick: () -> Unit) =
    AppMenuItem(text = { Text(stringResource(label)) }, onClick = onClick, leadingIcon = { Icon(icon, null) }, enabled = enabled)

/**
 * An option of a choice menu: the chosen one ([selected]) tinted, in the accent colour and with a check mark. In a menu
 * whose other rows have an icon, [indent] lines up one without.
 */
@Composable
fun ChoiceMenuItem(label: String, selected: Boolean, onClick: () -> Unit, icon: ImageVector? = null, indent: Boolean = false) {
    val accent = MaterialTheme.colorScheme.primary
    AppMenuItem(
        text = {
            Text(
                label,
                color = if (selected) accent else Color.Unspecified,
                fontWeight = if (selected) FontWeight.SemiBold else null,
            )
        },
        onClick = onClick,
        modifier = Modifier.semantics {
            role = Role.RadioButton
            this.selected = selected
        }.then(if (selected) Modifier.background(MaterialTheme.colorScheme.primary.copy(alpha = 0.12f), MaterialTheme.shapes.small) else Modifier),
        leadingIcon = when {
            icon != null -> ({ Icon(icon, null) })
            indent -> ({ Spacer(Modifier.size(24.dp)) })
            else -> null
        },
        trailingIcon = if (selected) {
            { Icon(Icons.Default.Check, contentDescription = null, tint = accent, modifier = Modifier.size(18.dp)) }
        } else {
            null
        },
    )
}

/** The current choice of a setting row that opens a menu: a pill with an arrow that turns while it is [open]. */
@Composable
fun MenuValue(text: String, open: Boolean, modifier: Modifier = Modifier) {
    val turn by animateFloatAsState(if (open) 180f else 0f, label = "menuArrow")
    Row(
        modifier
            .clip(CircleShape)
            .background(MaterialTheme.colorScheme.surfaceContainerHighest)
            .padding(start = 12.dp, end = 6.dp, top = 5.dp, bottom = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // The text gives way first where the pill's width is limited: the arrow always shows.
        Text(
            text,
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.primary,
            maxLines = 3,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false),
        )
        Icon(
            Icons.Default.ExpandMore,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(start = 2.dp).size(18.dp).rotate(turn),
        )
    }
}
