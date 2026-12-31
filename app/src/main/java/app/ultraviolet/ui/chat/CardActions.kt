package app.ultraviolet.ui.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Reply
import androidx.compose.material.icons.filled.AccountBox
import androidx.compose.material.icons.filled.AlternateEmail
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.ultraviolet.R
import app.ultraviolet.channels.twitchChannelUrl
import app.ultraviolet.twitch.chat.ChatMessage
import app.ultraviolet.ui.common.Browser
import app.ultraviolet.ui.common.ChipRow
import app.ultraviolet.ui.common.rememberCopy
import app.ultraviolet.ui.nav.LocalAppActions
import app.ultraviolet.ui.whispers.WhisperAction

/**
 * What anyone can do with a user from chat, on their card: mention, reply to their [last] message and whisper (with an
 * account: [canWrite]), open their channel, copy the name, block / unblock ([blocked]: null while not known), and report
 * on twitch.tv (Twitch has no report API).
 */
@Composable
internal fun UserCardActions(
    userId: String,
    login: String,
    blocked: Boolean?,
    isMe: Boolean,
    canWrite: Boolean,
    last: ChatMessage?,
    onMention: () -> Unit,
    onReply: (ChatMessage) -> Unit,
    onBlock: (Boolean) -> Unit,
    onDone: () -> Unit,
) {
    val context = LocalContext.current
    val copy = rememberCopy()
    CardActionRow {
        if (!isMe && canWrite) {
            CardAction(Icons.Default.AlternateEmail, stringResource(R.string.chat_mention), onClick = { onMention(); onDone() })
            if (last != null) {
                CardAction(Icons.AutoMirrored.Filled.Reply, stringResource(R.string.card_reply), onClick = { onReply(last); onDone() }, description = stringResource(R.string.card_reply_last))
            }
            WhisperAction(userId, login, onDone) // (ui/whispers)
        }
        // The channel's page (its stream is one tap from there).
        val openProfile = LocalAppActions.current.openProfile
        CardAction(Icons.Default.AccountBox, stringResource(R.string.card_channel), onClick = { openProfile(login); onDone() }, description = stringResource(R.string.card_open_channel))
    }
    ChipRow {
        AssistChip(
            onClick = { copy(login, login) },
            label = { Text(stringResource(R.string.chat_copy_name)) },
        )
        if (!isMe && canWrite && blocked != null) {
            AssistChip(
                onClick = { onBlock(!blocked) },
                label = { Text(stringResource(if (blocked) R.string.card_unblock else R.string.card_block)) },
            )
        }
        if (!isMe) {
            AssistChip(
                onClick = { Browser.open(context, twitchChannelUrl(login)) },
                label = { Text(stringResource(R.string.card_report)) },
            )
        }
    }
}

/** The everyday things on a user card, side by side in equal widths ([CardAction]); the rest goes under them as chips. */
@Composable
private fun CardActionRow(content: @Composable RowScope.() -> Unit) =
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(4.dp), content = content)

/** One of them: a round icon over its [label]. [description]: what it does, where the label is short for it. */
@Composable
internal fun RowScope.CardAction(icon: ImageVector, label: String, onClick: () -> Unit, description: String? = null) {
    Column(
        Modifier.weight(1f).clip(MaterialTheme.shapes.medium)
            .clickable(onClickLabel = description, role = Role.Button, onClick = onClick)
            .padding(vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(Modifier.size(44.dp).clip(CircleShape).background(MaterialTheme.colorScheme.secondaryContainer), contentAlignment = Alignment.Center) {
            Icon(icon, null, Modifier.size(22.dp), tint = MaterialTheme.colorScheme.onSecondaryContainer)
        }
        Text(label, style = MaterialTheme.typography.labelMedium, textAlign = TextAlign.Center, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}
