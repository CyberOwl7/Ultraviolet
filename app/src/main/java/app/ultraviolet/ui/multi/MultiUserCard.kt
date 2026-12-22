package app.ultraviolet.ui.multi

import android.content.ClipData
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AssistChip
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.ultraviolet.R
import app.ultraviolet.channels.twitchChannelUrl
import app.ultraviolet.ui.channel.ChatDecor
import app.ultraviolet.ui.channel.ChatLine
import app.ultraviolet.ui.chat.CHIP_LINES
import app.ultraviolet.ui.chat.CardHistoryText
import app.ultraviolet.ui.chat.ViewerCardFacts
import app.ultraviolet.ui.chat.ViewerCardHeader
import app.ultraviolet.ui.chat.ViewerCardHistoryRow
import app.ultraviolet.ui.chat.ViewerCardHistoryTitle
import app.ultraviolet.ui.chat.ViewerCardUi
import app.ultraviolet.ui.common.Browser
import kotlinx.coroutines.launch

/**
 * The multi-view chat's user card (tap a name): who they are, how long they have followed the channel the message
 * was written in, when they were last live, the actions everyone has (mention, reply, whisper, copy, open channel,
 * block, report), and their messages in that channel kept on the phone. The single stream's card without the
 * moderator tools (those need the channel open on its own).
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun MultiUserCard(card: ViewerCardUi, vm: MultiChatViewModel, decor: ChatDecor, badges: Map<String, Map<String, String>>) {
    val context = LocalContext.current
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    val m = card.message
    val lines = vm.lines
    val inChat = remember(lines.size, m.userId) {
        lines.filterIsInstance<ChatLine.Message>().filter { it.message.userId == m.userId && it.message.channelId == m.channelId }
            .map { it.message to it.deleted }.reversed()
    }
    val history = remember(inChat, card.history) { (inChat + card.history).distinctBy { it.first.id } }
    LaunchedEffect(vm) {
        vm.toasts.collect { Toast.makeText(context, it, Toast.LENGTH_SHORT).show() }
    }
    val done = vm::closeCard
    ModalBottomSheet(onDismissRequest = done) {
        LazyColumn(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            item {
                ViewerCardHeader(card) {
                    decor.channels[m.channelId]?.let { room ->
                        Text(
                            stringResource(R.string.multi_card_in_channel, room.name),
                            style = MaterialTheme.typography.labelMedium,
                            color = room.color,
                        )
                    }
                }
            }
            item { ViewerCardFacts(card) }
            item {
                val login = m.login
                val openProfile = app.ultraviolet.ui.nav.LocalAppActions.current.openProfile
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(CHIP_LINES)) {
                    if (!card.isMe && vm.canSend) {
                        AssistChip(onClick = { vm.inserts.insert("@$login "); done() }, label = { Text(stringResource(R.string.chat_mention)) })
                        val last = lines.lastOrNull { it is ChatLine.Message && it.message.userId == m.userId && it.message.channelId == m.channelId && !it.deleted } as? ChatLine.Message
                        if (last != null) {
                            AssistChip(onClick = { vm.replyTo(last.message); done() }, label = { Text(stringResource(R.string.card_reply_last)) })
                        }
                        app.ultraviolet.ui.whispers.WhisperChip(m.userId, login, done)
                    }
                    AssistChip(
                        onClick = { scope.launch { clipboard.setClipEntry(ClipEntry(ClipData.newPlainText(login, login))) } },
                        label = { Text(stringResource(R.string.chat_copy_name)) },
                    )
                    AssistChip(onClick = { openProfile(login); done() }, label = { Text(stringResource(R.string.card_open_channel)) })
                    val blocked = card.blocked
                    if (!card.isMe && vm.canSend && blocked != null) {
                        AssistChip(
                            onClick = { vm.setBlocked(m.userId, !blocked) },
                            label = { Text(stringResource(if (blocked) R.string.card_unblock else R.string.card_block)) },
                        )
                    }
                    if (!card.isMe) {
                        AssistChip(onClick = { Browser.open(context, twitchChannelUrl(login)) }, label = { Text(stringResource(R.string.card_report)) })
                    }
                }
            }
            item { ViewerCardHistoryTitle(card, history.size) }
            items(history, key = { "h" + it.first.id }) { (msg, deleted) ->
                ViewerCardHistoryRow(msg) { CardHistoryText(msg, deleted, vm.emotes.rooms, badges[msg.channelId].orEmpty(), decor) }
            }
            item { Spacer(Modifier.height(24.dp)) }
        }
    }
}
