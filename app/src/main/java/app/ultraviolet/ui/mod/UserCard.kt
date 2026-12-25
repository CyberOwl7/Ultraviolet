package app.ultraviolet.ui.mod

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.ultraviolet.R
import app.ultraviolet.mod.db.StoredMessage
import app.ultraviolet.settings.AppDateTime
import app.ultraviolet.twitch.helix.BannedUser
import app.ultraviolet.twitch.moderation.ChatCommands
import app.ultraviolet.twitch.publicapi.ModUserLogs
import app.ultraviolet.ui.common.Avatar
import app.ultraviolet.ui.common.ChipRow
import app.ultraviolet.ui.common.ConfirmDialog
import app.ultraviolet.ui.common.epochMillis
import app.ultraviolet.ui.common.relativeTime

/**
 * The user card a moderator gets by tapping a name: who this is (account and follow age), the actions (each asks before
 * it acts), private notes, what moderators did about them, and what they said here: Twitch's own record where it can be
 * read, else the phone's.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun UserCardSheet(
    card: UserCardState,
    vm: ChannelModViewModel,
    extras: @Composable (UserCardState) -> Unit,
    /** How a message of the history is drawn (the channel screen draws it like chat, with emotes). */
    messageText: @Composable (StoredMessage) -> Unit,
) {
    val context = LocalContext.current
    val messages by vm.cardMessages.collectAsStateWithLifecycle()
    val count by vm.cardMessageCount.collectAsStateWithLifecycle()
    val notes by vm.cardNotes.collectAsStateWithLifecycle()
    val log by vm.cardLog.collectAsStateWithLifecycle()
    val feed by vm.feed.collectAsStateWithLifecycle()
    var dialog by rememberSaveable { mutableStateOf<String?>(null) }
    var note by rememberSaveable(card.userId) { mutableStateOf("") }
    /** The note to delete, once that is confirmed. */
    var deleting by rememberSaveable(card.userId) { mutableStateOf<Long?>(null) }
    val name = card.displayName

    notes.firstOrNull { it.id == deleting }?.let { n ->
        ConfirmDialog(
            stringResource(R.string.mod_card_delete_note),
            n.text,
            stringResource(R.string.delete),
            onConfirm = { vm.deleteNote(n.id) },
            onDismiss = { deleting = null },
        )
    }
    ModalBottomSheet(onDismissRequest = vm::closeUserCard) {
        LazyColumn(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Avatar(card.user?.profileImageUrl, 56.dp)
                    Column(Modifier.padding(start = 12.dp)) {
                        app.ultraviolet.ui.channel.StvName(card.userId, name, MaterialTheme.typography.titleLarge)
                        if (!name.equals(card.login, ignoreCase = true)) {
                            Text(card.login, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
            item {
                val created = card.user?.createdAt?.let { ageOf(context, it) }
                if (created != null || !card.userRead) Text(
                    if (created != null) stringResource(R.string.mod_card_account_age, created) else stringResource(R.string.mod_card_loading),
                    style = MaterialTheme.typography.bodyMedium,
                )
                Text(
                    when (val f = card.follow) {
                        FollowInfo.Loading -> stringResource(R.string.mod_card_loading)
                        FollowInfo.NotFollowing -> stringResource(R.string.mod_card_not_following)
                        FollowInfo.Unknown -> stringResource(R.string.mod_card_follow_unknown)
                        is FollowInfo.Since -> stringResource(R.string.mod_card_following, ageOf(context, f.followedAt).orEmpty())
                    },
                    style = MaterialTheme.typography.bodyMedium,
                )
                lastLiveText(context, card.lastLive)?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
                feed.flags[card.userId]?.let { Text(flagText(it), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium) }
                card.ban?.let { Text(banText(it), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium) }
                Text(pluralStringResource(R.plurals.mod_card_message_count, count, count), style = MaterialTheme.typography.bodyMedium)
                if (card.protected) {
                    Text(stringResource(R.string.mod_card_protected), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                }
            }
            item { extras(card) }
            item {
                ChipRow {
                    TIMEOUT_PRESETS.forEach { seconds ->
                        AssistChip(
                            onClick = { vm.askTimeout(card.userId, name, seconds) },
                            label = { Text(formatDuration(context, seconds)) },
                        )
                    }
                    AssistChip(onClick = { dialog = CUSTOM }, label = { Text(stringResource(R.string.mod_timeout_custom)) })
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedButton(onClick = { dialog = BAN }) { Text(stringResource(R.string.mod_ban)) }
                    OutlinedButton(onClick = { vm.askUnban(card.userId, name) }) { Text(stringResource(R.string.mod_unban)) }
                    OutlinedButton(onClick = { dialog = WARN }) { Text(stringResource(R.string.mod_warn)) }
                    SuspicionButton(name, feed.suspicions[card.userId], known = card.userId in feed.suspicions) { vm.setSuspicion(card.userId, name, it) }
                    card.message?.takeIf { it.userId == card.userId }?.let { m ->
                        OutlinedButton(onClick = { vm.askDelete(m) }) { Text(stringResource(R.string.delete)) }
                    }
                }
            }
            item {
                HorizontalDivider()
                Text(stringResource(R.string.mod_card_notes), style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 6.dp))
            }
            items(notes, key = { "n" + it.id }) { n ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(n.text, style = MaterialTheme.typography.bodyMedium)
                        Text(relativeTime(n.createdAt), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline)
                    }
                    IconButton(onClick = { deleting = n.id }) { Icon(Icons.Default.Delete, stringResource(R.string.mod_card_delete_note)) }
                }
            }
            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = note,
                        onValueChange = { note = it.take(500) },
                        placeholder = { Text(stringResource(R.string.mod_card_note_hint)) },
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = { vm.addNote(note); note = "" }, enabled = note.isNotBlank()) {
                        Text(stringResource(R.string.mod_card_add_note))
                    }
                }
            }
            if (log.isNotEmpty()) {
                item { SectionTitle(stringResource(R.string.mod_card_log)) }
                items(log, key = { "l" + it.id }) { LogLine(context, it, side = 0.dp) }
            }
            val twitch = card.logs
            if (twitch != null) twitchLogs(twitch, card.logsState, onMore = vm::moreLogs)
            else {
                item {
                    SectionTitle(stringResource(R.string.mod_card_recent))
                    when (card.logsState) {
                        LogsState.Failed -> Text(stringResource(R.string.mod_card_logs_failed), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.outline)
                        LogsState.NoLogin -> Text(stringResource(R.string.mod_card_logs_login), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.outline)
                        LogsState.Loading, LogsState.Idle -> Unit
                    }
                    if (messages.isEmpty()) {
                        Text(stringResource(R.string.mod_card_no_history), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.outline)
                    }
                }
                items(messages, key = { "m" + it.id }) { m ->
                    Column {
                        Text(relativeTime(m.sentAt), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline)
                        messageText(m)
                    }
                }
            }
            item { Text("", Modifier.padding(bottom = 24.dp)) }
        }
    }

    when (dialog) {
        BAN -> BanDialog(name, onDismiss = { dialog = null }) { reason -> vm.ban(card.userId, name, reason) }
        WARN -> WarnDialog(name, onDismiss = { dialog = null }) { reason -> vm.warn(card.userId, name, reason) }
        CUSTOM -> CustomTimeoutDialog(
            name = name,
            onDismiss = { dialog = null },
            onConfirm = { seconds, reason -> dialog = null; vm.timeout(card.userId, name, seconds, reason) },
        )
    }
}

@Composable
private fun SectionTitle(text: String) {
    HorizontalDivider(Modifier.padding(top = 6.dp))
    Text(text, style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 6.dp))
}

/** Twitch's own record of the user in this channel: moderators' comments, then messages, held ones and what was done, newest first. */
private fun LazyListScope.twitchLogs(logs: ModUserLogs, state: LogsState, onMore: () -> Unit) {
    if (logs.comments.isNotEmpty()) {
        item { SectionTitle(stringResource(R.string.mod_card_comments)) }
        items(logs.comments, key = { "c" + it.id }) { c ->
            Column {
                Text(c.text, style = MaterialTheme.typography.bodyMedium)
                Text("${c.author} · ${whenText(c.at)}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline)
            }
        }
    }
    item {
        SectionTitle(stringResource(R.string.mod_card_twitch_logs))
        if (logs.entries.isEmpty()) Text(stringResource(R.string.mod_card_twitch_logs_none), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.outline)
    }
    items(logs.entries, key = { "t" + it.id }) { TwitchLogLine(it) }
    if (logs.next != null || state == LogsState.Failed) item {
        when (state) {
            LogsState.Loading -> Text(stringResource(R.string.mod_card_loading), style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(12.dp))
            else -> TextButton(onClick = onMore) { Text(stringResource(if (state == LogsState.Failed) R.string.try_again else R.string.load_more)) }
        }
    }
}

@Composable
private fun TwitchLogLine(entry: ModUserLogs.Entry) = Column {
    val note = when (entry) {
        is ModUserLogs.Message -> if (entry.deleted) stringResource(R.string.mod_removed) else null
        is ModUserLogs.Held -> when (entry.status) {
            "ALLOWED" -> entry.by?.let { stringResource(R.string.mod_held_allowed_by, it) } ?: stringResource(R.string.mod_held_allowed)
            "DENIED" -> entry.by?.let { stringResource(R.string.mod_held_denied_by, it) } ?: stringResource(R.string.mod_held_denied)
            "EXPIRED" -> stringResource(R.string.mod_held_expired)
            else -> stringResource(R.string.mod_held_waiting)
        }
        is ModUserLogs.Action -> null
    }
    val text = when (entry) {
        is ModUserLogs.Message -> entry.text
        is ModUserLogs.Held -> entry.text
        is ModUserLogs.Action -> entry.text
    }
    val action = entry is ModUserLogs.Action
    Text(whenText(entry.at), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline)
    Text(text, style = MaterialTheme.typography.bodyMedium, fontWeight = if (action) FontWeight.SemiBold else null, color = if (action) MaterialTheme.colorScheme.primary else Color.Unspecified)
    note?.let { Text(it, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error) }
}

@Composable
private fun whenText(rfc3339: String): String = epochMillis(rfc3339)?.let { timeText(LocalContext.current, it) }.orEmpty()

/** Asks before a ban, with an optional reason. */
@Composable
fun BanDialog(name: String, onDismiss: () -> Unit, onConfirm: (reason: String) -> Unit) = ReasonDialog(
    title = stringResource(R.string.mod_ban_confirm_title, name),
    text = stringResource(R.string.mod_ban_confirm_text),
    confirm = stringResource(R.string.mod_ban),
    reasonRequired = false,
    onDismiss = onDismiss,
    onConfirm = onConfirm,
)

/** Asks what to warn [name] for. */
@Composable
fun WarnDialog(name: String, onDismiss: () -> Unit, onConfirm: (reason: String) -> Unit) = ReasonDialog(
    title = stringResource(R.string.mod_warn_title, name),
    text = stringResource(R.string.mod_warn_text),
    confirm = stringResource(R.string.mod_warn),
    reasonRequired = true,
    onDismiss = onDismiss,
    onConfirm = onConfirm,
)

/** A confirmation with an optional (or required) reason, as Twitch shows it to the user. Closed by [onDismiss] on either answer. */
@Composable
fun ReasonDialog(
    title: String,
    text: String,
    confirm: String,
    reasonRequired: Boolean,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    var reason by rememberSaveable { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column {
                Text(text)
                OutlinedTextField(
                    value = reason,
                    onValueChange = { reason = it.take(500) },
                    label = { Text(stringResource(if (reasonRequired) R.string.mod_reason_required else R.string.mod_reason_optional)) },
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { onDismiss(); onConfirm(reason.trim()) }, enabled = !reasonRequired || reason.isNotBlank()) {
                Text(confirm, fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

@Composable
internal fun CustomTimeoutDialog(name: String, onDismiss: () -> Unit, onConfirm: (Int, String?) -> Unit) {
    var duration by rememberSaveable { mutableStateOf("") }
    var reason by rememberSaveable { mutableStateOf("") }
    // A bare number means minutes here (the usual unit for a custom timeout); "30s", "2h", "3d", "1w" work too.
    val seconds = ChatCommands.parseDuration(duration.trim(), defaultUnitSeconds = 60)
        ?.takeIf { it in 1..ChatCommands.MAX_TIMEOUT_SECONDS }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.mod_timeout_custom_title, name)) },
        text = {
            Column {
                OutlinedTextField(
                    value = duration,
                    onValueChange = { duration = it.take(12) },
                    label = { Text(stringResource(R.string.mod_timeout_duration)) },
                    supportingText = {
                        Text(seconds?.let { formatDuration(LocalContext.current, it) } ?: stringResource(R.string.mod_timeout_duration_help))
                    },
                    isError = duration.isNotBlank() && seconds == null,
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = reason,
                    onValueChange = { reason = it.take(500) },
                    label = { Text(stringResource(R.string.mod_reason_optional)) },
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { seconds?.let { onConfirm(it, reason.trim().ifBlank { null }) } }, enabled = seconds != null) {
                Text(stringResource(R.string.mod_timeout))
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

private const val BAN = "ban"
private const val WARN = "warn"
private const val CUSTOM = "custom"
/** The timeout lengths with a button of their own. */
internal val TIMEOUT_PRESETS = listOf(60, 600, 3600, 86_400)

/** "Banned by x" or "Timed out until ... by x", with the reason when there is one. */
@Composable
internal fun banText(b: BannedUser): String {
    val by = b.moderatorName.ifBlank { b.moderatorLogin }
    val what = if (b.isTimeout) stringResource(R.string.mod_card_timed_out_until, untilText(b.expiresAt), by)
    else stringResource(R.string.mod_card_banned_by, by)
    return if (b.reason.isBlank()) what else "$what · ${b.reason}"
}

/** The local day and time of [rfc3339] (a timeout's end), or the text itself when it can't be read. */
@Composable
internal fun untilText(rfc3339: String): String {
    val context = LocalContext.current
    return epochMillis(rfc3339)?.let { AppDateTime.dayAndDate(context, it) + " " + AppDateTime.time(context, it) } ?: rfc3339
}
