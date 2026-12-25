package app.ultraviolet.ui.mod

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import app.ultraviolet.R
import app.ultraviolet.twitch.helix.Suspicion
import app.ultraviolet.ui.common.AppDropdownMenu
import app.ultraviolet.ui.common.AppMenuItem

// Marking a user as suspicious (Twitch's "Monitor" and "Restrict").

/** What the snackbar says once [name] is marked [suspicion]. */
fun suspicionText(name: String, suspicion: Suspicion?) = ModText.Res(
    when (suspicion) {
        Suspicion.Monitored -> R.string.mod_monitored
        Suspicion.Restricted -> R.string.mod_restricted
        null -> R.string.mod_unsuspected
    },
    listOf(name),
)

/**
 * How Twitch treats the user [name], [now] ([known]: Twitch said so; it can't be asked), and the other ways to choose from. A
 * user nothing is known about can have a mark, so taking it off is always offered.
 * Asks before [onMark].
 */
@Composable
fun SuspicionButton(name: String, now: Suspicion?, known: Boolean, onMark: (Suspicion?) -> Unit) {
    var menu by remember { mutableStateOf(false) }
    var ask by remember { mutableStateOf<ModAsk?>(null) }
    ModAskDialog(ask) { ask = null }
    Box {
        OutlinedButton(onClick = { menu = true }) {
            Text(
                stringResource(
                    when (now) {
                        Suspicion.Monitored -> R.string.mod_suspicion_monitored
                        Suspicion.Restricted -> R.string.mod_suspicion_restricted
                        null -> R.string.mod_suspicion_mark
                    },
                ),
            )
        }
        AppDropdownMenu(menu, onDismissRequest = { menu = false }) {
            @Composable
            fun choice(to: Suspicion?, title: Int, summary: Int) = AppMenuItem(
                text = {
                    Column {
                        Text(stringResource(title))
                        Text(stringResource(summary), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                },
                trailingIcon = if (known && now == to) ({ Icon(Icons.Default.Check, stringResource(R.string.mod_suspicion_current)) }) else null,
                onClick = {
                    menu = false
                    if (!known || now != to) ask = ModAsk(ModQuestions.suspicion(name, to)) { onMark(to) }
                },
            )
            choice(Suspicion.Monitored, R.string.mod_suspicion_monitor, R.string.mod_suspicion_monitor_summary)
            choice(Suspicion.Restricted, R.string.mod_suspicion_restrict, R.string.mod_suspicion_restrict_summary)
            choice(null, R.string.mod_suspicion_none, R.string.mod_suspicion_none_summary)
        }
    }
}
