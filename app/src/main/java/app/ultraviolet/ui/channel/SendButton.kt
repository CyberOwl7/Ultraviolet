package app.ultraviolet.ui.channel

import android.os.SystemClock
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.outlined.History
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.ultraviolet.R
import app.ultraviolet.chat.SentMessages
import app.ultraviolet.chat.SlowMode
import app.ultraviolet.twitch.moderation.ChatCommands
import app.ultraviolet.ui.common.AppDropdownMenu
import app.ultraviolet.ui.common.AppMenuItem
import kotlinx.coroutines.delay

/** Whether [text] has to wait for slow mode: commands are no chat messages, but /me is one. */
fun waitsForSlowMode(text: String): Boolean {
    val trimmed = text.trim()
    return app.ultraviolet.chat.MeCommand.body(trimmed) != null || !ChatCommands.isCommand(trimmed)
}

/** How long (ms) until the user can write again under [slow], counting down. */
@Composable
fun rememberSlowWait(slow: SlowMode): Long {
    var now by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    LaunchedEffect(slow) {
        while (true) {
            now = SystemClock.elapsedRealtime()
            val left = slow.waitMs(now)
            if (left <= 0) break
            delay((left % 1_000).takeIf { it > 0 } ?: 1_000) // to the next whole second
        }
    }
    // Not older than the state it is about: a message sent just now counts at once.
    return slow.waitMs(maxOf(now, slow.lastSentAt ?: 0L))
}

/**
 * The end of a chat box: Send, the seconds left under slow mode ([waitMs]), or, with nothing typed, the user's last
 * messages ([sent]) to put back into the box ([onPick]).
 */
@Composable
fun SendButton(
    text: String,
    sending: Boolean,
    waitMs: Long,
    slowSeconds: Int,
    sent: List<String>,
    onSend: () -> Unit,
    onPick: (String) -> Unit,
    enabled: Boolean = true,
) {
    var menu by remember { mutableStateOf(false) }
    val blank = text.isBlank()
    val waiting = waitMs > 0 && (blank || waitsForSlowMode(text))
    val again = blank && sent.isNotEmpty()
    Box(contentAlignment = Alignment.Center) {
        IconButton(
            onClick = { if (again) menu = true else onSend() },
            enabled = again || (enabled && !sending && !blank && !waiting),
            // Bright when there's something to send; dimmed otherwise.
            colors = IconButtonDefaults.iconButtonColors(
                contentColor = if (again) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.primary,
                disabledContentColor = LocalContentColor.current.copy(alpha = if (waiting) 0.75f else 0.38f),
            ),
        ) {
            when {
                waiting -> {
                    val seconds = ((waitMs + 999) / 1_000).toInt()
                    val label = pluralStringResource(R.plurals.slow_mode_wait, seconds, seconds)
                    Box(Modifier.clearAndSetSemantics { contentDescription = label }, contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(
                            progress = { (waitMs / (slowSeconds.coerceAtLeast(1) * 1_000f)).coerceIn(0f, 1f) },
                            modifier = Modifier.size(32.dp),
                            strokeWidth = 2.dp,
                        )
                        Text(if (seconds < 100) "$seconds" else "${seconds / 60}m", style = MaterialTheme.typography.labelMedium)
                    }
                }
                again -> Icon(Icons.Outlined.History, stringResource(R.string.sent_messages))
                else -> Icon(Icons.AutoMirrored.Filled.Send, stringResource(R.string.send))
            }
        }
        // The newest is nearest to the finger: at the bottom, as in chat, where a long list starts.
        AppDropdownMenu(
            menu,
            onDismissRequest = { menu = false },
            modifier = Modifier.widthIn(max = 320.dp).heightIn(max = 360.dp),
            scrollState = remember(menu) { ScrollState(Int.MAX_VALUE) },
        ) {
            sent.asReversed().forEach { message ->
                AppMenuItem(
                    text = { Text(message, maxLines = 2, overflow = TextOverflow.Ellipsis) },
                    onClick = {
                        menu = false
                        onPick(message)
                    },
                )
            }
        }
    }
}

/** [text] in the chat box, with the cursor at its end. */
fun inBox(text: String) = TextFieldValue(text, TextRange(text.length))

/** A keyboard's up and down keys in an empty chat box go through the messages the user [sent] (see SentMessages.step). */
fun Modifier.sentMessageKeys(text: String, sent: List<String>, onPick: (String) -> Unit): Modifier = onPreviewKeyEvent { e ->
    val older = when (e.key) {
        Key.DirectionUp -> true
        Key.DirectionDown -> false
        else -> return@onPreviewKeyEvent false
    }
    val next = SentMessages.step(sent, text, older) ?: return@onPreviewKeyEvent false
    if (e.type == KeyEventType.KeyDown) onPick(next)
    true
}
