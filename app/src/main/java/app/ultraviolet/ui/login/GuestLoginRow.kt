package app.ultraviolet.ui.login

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.ultraviolet.R
import app.ultraviolet.ui.nav.LocalAppActions

/** For guests, where something needs an account: what it is ([text]) and Log in beside it (AppActions.logIn). */
@Composable
fun GuestLoginRow(text: String, modifier: Modifier = Modifier) {
    val logIn = LocalAppActions.current.logIn
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(
            text,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f).padding(end = 8.dp),
        )
        TextButton(onClick = logIn) { Text(stringResource(R.string.log_in)) }
    }
}

/** [GuestLoginRow] on a card of its own, between a page's other contents. */
@Composable
fun GuestLoginCard(text: String, modifier: Modifier = Modifier) {
    Surface(modifier.fillMaxWidth(), shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surfaceContainerHigh) {
        GuestLoginRow(text, Modifier.padding(start = 16.dp, end = 4.dp, top = 6.dp, bottom = 6.dp))
    }
}
