package app.ultraviolet.ui.common

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp

/**
 * A tab of a tab row by its name: the open one in the accent colour, the others grey (Material gives all of them the
 * accent). [count]: how many things wait there, as a badge.
 */
@Composable
fun TextTab(@StringRes label: Int, selected: Boolean, count: Int = 0, onClick: () -> Unit) = Tab(
    selected = selected,
    onClick = onClick,
    text = {
        if (count > 0) {
            BadgedBox(badge = { Badge { Text(count.toString()) } }) { Text(stringResource(label), Modifier.padding(end = 10.dp)) }
        } else {
            Text(stringResource(label))
        }
    },
    unselectedContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
)
