package app.ultraviolet.ui.chat

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.ultraviolet.emotes.Cheers
import app.ultraviolet.emotes.GifPreviews
import app.ultraviolet.mod.db.StoredMessage
import app.ultraviolet.twitch.chat.ChatMessage
import app.ultraviolet.twitch.chat.Fragment
import app.ultraviolet.twitch.emotes.RoomEmotes
import app.ultraviolet.ui.channel.ChatDecor
import app.ultraviolet.ui.channel.ChatLine
import app.ultraviolet.ui.channel.ChatTextLook
import app.ultraviolet.ui.channel.LINE_HEIGHT
import app.ultraviolet.ui.channel.buildChatText
import app.ultraviolet.ui.channel.readableNameColor
import app.ultraviolet.ui.theme.isDark

/**
 * A message in a user card's history, drawn as in chat (badges, coloured name, Twitch and 7TV/BTTV/FFZ emotes,
 * animated) by the chat's own text builder. Messages from the phone's log or recent-messages come back with Twitch's
 * emotes but third-party emotes only as words, so they are resolved here against the room each was sent in
 * (Shared Chat: the source channel), and again once that room's emotes have loaded. Deleted ones are struck through.
 */
@Composable
fun CardHistoryText(
    message: ChatMessage,
    deleted: Boolean,
    rooms: RoomEmotes,
    badges: Map<String, String>,
    decor: ChatDecor,
    modifier: Modifier = Modifier,
    fontSize: TextUnit = 14.sp,
) {
    val loaded by rooms.loaded.collectAsStateWithLifecycle()
    val resolved = remember(message, loaded) { rooms.resolve(message, fallbackRoom = message.channelId) }
    val dark = MaterialTheme.colorScheme.isDark
    val muted = MaterialTheme.colorScheme.outline
    val nameColor = readableNameColor(message.color, message.userId, dark)
    val (text, inline) = remember(resolved, badges, decor.channelBadges, decor.prefs, dark, nameColor, muted, fontSize, Cheers.version, GifPreviews.enabled, GifPreviews.chatGifs) {
        val look = ChatTextLook(badgeScale = decor.prefs.badgeScale, showBadge = decor::showBadge, meStyle = decor.prefs.meStyle)
        buildChatText(ChatLine.Message(resolved, deleted = false, mentionsMe = false), decor.badgesFor(resolved, badges), fontSize, dark, nameColor, muted, look)
    }
    Text(
        text,
        inlineContent = inline,
        fontSize = fontSize,
        lineHeight = fontSize * LINE_HEIGHT,
        fontStyle = if (deleted) FontStyle.Italic else null,
        textDecoration = if (deleted) TextDecoration.LineThrough else null,
        color = if (deleted) muted else MaterialTheme.colorScheme.onSurface,
        modifier = modifier,
    )
}

/**
 * A line of a moderator's card (ui/mod), which keeps only the text of each message (ModHistory). The same message
 * is usually still in [lines] (with Twitch's emotes and badges); otherwise its words are drawn as a plain message,
 * where third-party emotes still show (Twitch's can't be told from words).
 */
@Composable
fun ModCardHistoryText(
    stored: StoredMessage,
    lines: List<ChatLine>,
    rooms: RoomEmotes,
    badges: Map<String, String>,
    decor: ChatDecor,
    modifier: Modifier = Modifier,
) {
    // Looked for among new lines only until it's found (then nothing is read, so nothing runs again): a card has many
    // rows, a chat thousands of lines.
    val inChat by remember(stored.id, lines) {
        var found: ChatMessage? = null
        derivedStateOf {
            found ?: (lines.lastOrNull { it is ChatLine.Message && it.message.id == stored.id } as? ChatLine.Message)?.message.also { found = it }
        }
    }
    val message = remember(stored, inChat) { storedAsMessage(stored, inChat) }
    CardHistoryText(message, stored.deleted, rooms, badges, decor, modifier)
}

internal fun storedAsMessage(stored: StoredMessage, fromChat: ChatMessage?): ChatMessage = fromChat ?: ChatMessage(
    id = stored.id,
    channelId = stored.channelId,
    userId = stored.userId,
    login = stored.login,
    displayName = stored.displayName,
    color = "",
    badges = emptyList(),
    fragments = listOf(Fragment.Text(stored.text)),
    text = stored.text,
    messageType = "text",
    bits = 0,
    reply = null,
    sourceChannelId = null,
    timestamp = "",
)
