package app.ultraviolet.ui.common

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.ultraviolet.R

/** Not Twitch's app, and what its developer has to do with Twitch: on the login screen and in Settings. */
@Composable
fun UnofficialNotice(modifier: Modifier = Modifier) {
    OutlinedCard(modifier) {
        Row(Modifier.padding(16.dp)) {
            Icon(Icons.Outlined.Info, null, Modifier.padding(end = 12.dp).size(20.dp), tint = MaterialTheme.colorScheme.primary)
            Column {
                Text(stringResource(R.string.unofficial_title), style = MaterialTheme.typography.titleSmall)
                Text(
                    stringResource(R.string.unofficial_text),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
        }
    }
}

/** The same in one line, over the pages of twitch.tv on which a password is typed. */
@Composable
fun UnofficialLine(modifier: Modifier = Modifier) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Outlined.Info, null, Modifier.padding(end = 6.dp).size(16.dp), tint = MaterialTheme.colorScheme.primary)
        Text(stringResource(R.string.unofficial_title), style = MaterialTheme.typography.labelMedium)
    }
}
