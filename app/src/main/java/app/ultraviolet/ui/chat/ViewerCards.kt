package app.ultraviolet.ui.chat

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.ultraviolet.R
import app.ultraviolet.channels.ChannelDirectory
import app.ultraviolet.chat.ChatLog
import app.ultraviolet.session.SessionStore
import app.ultraviolet.twitch.chat.ChatMessage
import app.ultraviolet.twitch.helix.HelixClient
import app.ultraviolet.twitch.helix.blockUser
import app.ultraviolet.twitch.helix.getBlockedUsers
import app.ultraviolet.twitch.helix.unblockUser
import app.ultraviolet.twitch.publicapi.ViewerGql
import app.ultraviolet.ui.channel.ChatLine
import app.ultraviolet.ui.channel.formatFullTime
import app.ultraviolet.ui.channel.sentAtMillis
import app.ultraviolet.ui.common.Avatar
import app.ultraviolet.ui.common.relativeTime
import app.ultraviolet.ui.mod.ageOf
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * The everyone's user card (tap a name) behind a single stream's chat and the multi-view chat: who they are, since
 * when they follow the channel the message was written in, when they were last live, their messages kept on the
 * phone, and blocking. One per view model (not a singleton): the block list is read with the first card.
 */
class ViewerCards @Inject constructor(
    private val directory: ChannelDirectory,
    private val session: SessionStore,
    private val helix: HelixClient,
    private val gql: ViewerGql,
    private val chatLog: ChatLog,
) {
    private val _card = MutableStateFlow<ViewerCardUi?>(null)
    /** The card open now. */
    val card: StateFlow<ViewerCardUi?> = _card.asStateFlow()
    @Volatile private var blockedIds: Set<String>? = null

    /** Opens [m]'s author's card; [channelId] is the channel it was written in when the message doesn't say. */
    fun open(scope: CoroutineScope, m: ChatMessage, channelId: String, historyLimit: Int) {
        val me = session.account
        _card.value = ViewerCardUi(m, isMe = me?.userId == m.userId, blocked = blockedIds?.let { m.userId in it })
        val followIn = m.originChannelId.ifEmpty { channelId }
        scope.launch {
            val user = runCatching { directory.user(m.login) }.getOrNull()
            update(m) { it.copy(user = user) }
        }
        scope.launch {
            // Helix tells only moderators; the website's API tells anyone (unofficial, may fail).
            val result = runCatching { gql.followedAt(m.userId, followIn) }
            update(m) { it.copy(followedAt = result.getOrNull(), followKnown = result.isSuccess, followLoading = false) }
        }
        scope.launch {
            val lastLive = runCatching { gql.lastLive(m.userId) }.getOrNull()
            update(m) { it.copy(lastLive = lastLive) }
        }
        scope.launch {
            val history = chatLog.byUser(m.channelId, m.userId, historyLimit)
            val count = chatLog.countByUser(m.channelId, m.userId)
            update(m) { it.copy(history = history, count = count) }
        }
        if (me != null && blockedIds == null) {
            scope.launch {
                blockedIds = runCatching { helix.getBlockedUsers(me.userId).map { it.userId }.toSet() }.getOrNull()
                update(m) { it.copy(blocked = blockedIds?.let { ids -> m.userId in ids }) }
            }
        }
    }

    private fun update(m: ChatMessage, change: (ViewerCardUi) -> ViewerCardUi) =
        _card.update { if (it?.message == m) change(it) else it } // not another message's, or another channel's, card

    fun close() {
        _card.value = null
    }

    /** Blocks or unblocks [userId]; [toast] gets the note to show (done, or failed). */
    fun setBlocked(scope: CoroutineScope, userId: String, block: Boolean, toast: (Int) -> Unit) {
        if (session.account == null) return
        scope.launch {
            val ok = runCatching { if (block) helix.blockUser(userId) else helix.unblockUser(userId) }.isSuccess
            if (ok) {
                blockedIds = (blockedIds ?: emptySet()).let { if (block) it + userId else it - userId }
                _card.update { if (it?.message?.userId == userId) it.copy(blocked = block) else it }
            }
            toast(
                when {
                    !ok -> R.string.card_block_failed
                    block -> R.string.card_blocked
                    else -> R.string.card_unblocked
                },
            )
        }
    }

    /** Whether [userId] is blocked, if the block list was loaded (it is with the first user card). */
    fun blockedState(userId: String): Boolean? = blockedIds?.let { userId in it }
}

/**
 * Their messages, newest first, each with whether it was deleted: those in [lines] (the phone's log may not have them
 * yet), then the log's.
 */
@Composable
internal fun rememberCardHistory(card: ViewerCardUi, lines: List<ChatLine>): List<Pair<ChatMessage, Boolean>> {
    val m = card.message
    // Derived, so a busy chat redraws the card only when something of theirs changes.
    val inChat = remember(lines, m.userId, m.channelId) {
        derivedStateOf {
            lines.mapNotNull { line ->
                (line as? ChatLine.Message)?.takeIf { it.message.userId == m.userId && it.message.channelId == m.channelId }
                    ?.let { it.message to it.deleted }
            }.asReversed()
        }
    }.value
    return remember(inChat, card.history) { (inChat + card.history).distinctBy { it.first.id } }
}

/** The card's top: avatar and names, then [below] (the multi-view says which channel). */
@Composable
internal fun ViewerCardHeader(card: ViewerCardUi, below: @Composable () -> Unit = {}) {
    val m = card.message
    Row(verticalAlignment = Alignment.CenterVertically) {
        Avatar(card.user?.profileImageUrl, 56.dp)
        Column(Modifier.padding(start = 12.dp)) {
            app.ultraviolet.ui.channel.StvName(m.userId, m.displayName, MaterialTheme.typography.titleLarge)
            if (!m.displayName.equals(m.login, ignoreCase = true)) {
                Text(m.login, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            app.ultraviolet.chat.pronounsOf(m.login)?.let {
                Text(stringResource(R.string.pronouns_card, it), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            below()
        }
    }
}

/** Account age, follow age and last live. */
@Composable
internal fun ViewerCardFacts(card: ViewerCardUi) {
    val context = LocalContext.current
    Column {
        val created = card.user?.createdAt?.takeIf { it.isNotBlank() }?.let { ageOf(context, it) }
        Text(
            if (created != null) stringResource(R.string.mod_card_account_age, created) else stringResource(R.string.mod_card_loading),
            style = MaterialTheme.typography.bodyMedium,
        )
        Text(
            when {
                card.followLoading -> stringResource(R.string.mod_card_loading)
                !card.followKnown -> stringResource(R.string.mod_card_follow_unknown)
                // Twitch shows follows to the channel's mods only (mods get the mod card, Helix): no date here is no
                // answer, not "not following".
                card.followedAt == null -> stringResource(R.string.viewer_card_follow_mods_only)
                else -> stringResource(R.string.mod_card_following, ageOf(context, card.followedAt).orEmpty())
            },
            style = MaterialTheme.typography.bodyMedium,
        )
        app.ultraviolet.ui.mod.lastLiveText(context, card.lastLive)?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
    }
}

/** The heading over their messages; [shown] how many are listed. */
@Composable
internal fun ViewerCardHistoryTitle(card: ViewerCardUi, shown: Int) {
    Column {
        HorizontalDivider()
        Text(stringResource(R.string.card_history_title), style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 6.dp))
        val n = card.count.coerceAtLeast(shown)
        Text(
            pluralStringResource(R.plurals.card_history_note, n, n),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.outline,
        )
    }
}

/** One of their messages: when, then [text]. */
@Composable
internal fun ViewerCardHistoryRow(m: ChatMessage, text: @Composable () -> Unit) {
    Column {
        Text(
            relativeTime(m.sentAtMillis()) + " · " + formatFullTime(LocalContext.current, m.sentAtMillis()),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.outline,
        )
        text()
    }
}
