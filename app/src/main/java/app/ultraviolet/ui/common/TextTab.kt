package app.ultraviolet.ui.common

import androidx.annotation.StringRes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource

/** A tab of a tab row by its name: the open one in the accent colour, the others grey (Material gives all of them the accent). */
@Composable
fun TextTab(@StringRes label: Int, selected: Boolean, onClick: () -> Unit) = Tab(
    selected = selected,
    onClick = onClick,
    text = { Text(stringResource(label)) },
    unselectedContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
)
