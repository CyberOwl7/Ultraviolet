package app.ultraviolet.ui.chat

import android.widget.Toast
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.ultraviolet.R
import app.ultraviolet.twitch.publicapi.ShareResult
import kotlinx.coroutines.launch

private const val MESSAGE_MAX = 500

/**
 * Sharing the watch streak in chat, with an optional message, as the website's share button does (a notice under the
 * viewer's name). Fits phones in either orientation and tablets: the platform's dialog width (capped for big screens),
 * and the content scrolls when the keyboard leaves little height (landscape). If Twitch takes the share but not the
 * message, the message goes as a normal chat line right after ([sendToChat]).
 */
@Composable
fun ShareStreakDialog(
    count: Int,
    onDismiss: () -> Unit,
    /** After a share went through and the dialog's part is done (closes the offer). */
    onShared: () -> Unit,
    share: suspend (String) -> ShareResult,
    sendToChat: suspend (String) -> Boolean,
) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val scope = rememberCoroutineScope()
    var message by rememberSaveable { mutableStateOf("") }
    // Not saved across a rotation: the send itself doesn't survive one, so a saved "sending" would stick.
    var sending by remember { mutableStateOf(false) }
    var error by rememberSaveable { mutableStateOf<String?>(null) }
    val shared = stringResource(R.string.streak_share_done)
    val sharedApart = stringResource(R.string.streak_share_done_message_apart)
    val sharedNotSent = stringResource(R.string.streak_share_done_message_failed)
    val integrity = stringResource(R.string.streak_share_integrity)

    AlertDialog(
        onDismissRequest = { if (!sending) onDismiss() },
        modifier = Modifier.widthIn(max = 560.dp),
        title = { Text(pluralStringResource(R.plurals.streak_share_title, count, count)) },
        text = {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
                Text(stringResource(R.string.streak_share_explain), style = MaterialTheme.typography.bodyMedium)
                OutlinedTextField(
                    value = message,
                    onValueChange = { message = it.take(MESSAGE_MAX); error = null },
                    label = { Text(stringResource(R.string.streak_share_message)) },
                    enabled = !sending,
                    maxLines = 4,
                    modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
                )
                error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 8.dp)) }
            }
        },
        confirmButton = {
            TextButton(
                enabled = !sending,
                onClick = {
                    sending = true
                    error = null
                    scope.launch {
                        when (val result = share(message)) {
                            ShareResult.Shared -> {
                                Toast.makeText(context, shared, Toast.LENGTH_SHORT).show()
                                onDismiss()
                                onShared()
                            }
                            ShareResult.SharedWithoutMessage -> {
                                // The chat line first, while this dialog (and its scope) is still there.
                                val sent = message.isBlank() || sendToChat(message.trim())
                                Toast.makeText(context, if (sent) sharedApart else sharedNotSent, Toast.LENGTH_LONG).show()
                                onDismiss()
                                onShared()
                            }
                            ShareResult.IntegrityRequired -> error = integrity
                            is ShareResult.Failed -> error = resources.getString(R.string.streak_share_failed, result.reason)
                        }
                        sending = false
                    }
                },
            ) {
                if (sending) CircularProgressIndicator(Modifier.padding(end = 8.dp).size(16.dp), strokeWidth = 2.dp)
                Text(stringResource(R.string.streak_share_confirm))
            }
        },
        dismissButton = { TextButton(onClick = onDismiss, enabled = !sending) { Text(stringResource(android.R.string.cancel)) } },
    )
}
