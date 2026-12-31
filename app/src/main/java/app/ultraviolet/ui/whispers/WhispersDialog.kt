package app.ultraviolet.ui.whispers

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Mail
import androidx.compose.material3.Badge
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.TextButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.ultraviolet.R
import app.ultraviolet.background.screenScope
import app.ultraviolet.ui.common.rememberSafeScope
import app.ultraviolet.ui.mod.CommandQuestionDialog
import app.ultraviolet.ui.mod.CommandQuestions
import app.ultraviolet.settings.AppDateTime
import app.ultraviolet.twitch.catching
import app.ultraviolet.twitch.helix.HelixClient
import app.ultraviolet.twitch.helix.User
import app.ultraviolet.ui.chat.CardAction
import app.ultraviolet.ui.common.AppMenuItem
import app.ultraviolet.ui.common.ChannelRow
import app.ultraviolet.ui.common.ConfirmDialog
import app.ultraviolet.ui.common.EmptyState
import app.ultraviolet.ui.common.FullScreenDialog
import app.ultraviolet.ui.follow.FollowActionsViewModel
import app.ultraviolet.whispers.Whispers
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.launch
import javax.inject.Inject
import android.text.format.DateUtils

@HiltViewModel
class WhispersViewModel @Inject constructor(val whispers: Whispers, private val helix: HelixClient) : ViewModel(screenScope()) {
    /** Asked before the same whisper goes out twice. */
    val questions = CommandQuestions()

    /** A new conversation by login: the user, or null when there's no such user. */
    suspend fun find(login: String): User? =
        catching { helix.getUsers(logins = listOf(login.trim().removePrefix("@").lowercase())).firstOrNull() }.getOrNull()
}

/**
 * The whispers window, over whatever screen is open (from the home menu, a user card or a notification): the
 * conversations, newest first, then one conversation with its box. Placed once, in AppNav.
 */
@Composable
fun WhispersHost(vm: WhispersViewModel = hiltViewModel()) {
    val open by vm.whispers.ui.collectAsStateWithLifecycle()
    val current = open ?: return
    val list = current.isEmpty()
    val conversations by vm.whispers.conversations.collectAsStateWithLifecycle()
    val conversation = conversations.firstOrNull { it.userId == current }
    val name = conversation?.let { it.displayName.ifBlank { it.login } }.orEmpty()
    var deleting by remember(current) { mutableStateOf(false) }
    FullScreenDialog(
        if (list) stringResource(R.string.whispers_title) else name,
        onDismiss = vm.whispers::close,
        onBack = if (list) null else vm.whispers::openList,
        actions = {
            if (!list) IconButton(onClick = { deleting = true }) { Icon(Icons.Default.Delete, stringResource(R.string.whispers_delete)) }
        },
    ) { if (list) ConversationList(vm, conversations) else ConversationView(vm, current, conversation) }
    if (deleting) {
        ConfirmDialog(
            stringResource(R.string.whispers_delete_title),
            stringResource(R.string.whispers_delete_text, name),
            stringResource(R.string.delete),
            onConfirm = { vm.whispers.delete(current); vm.whispers.openList() },
            onDismiss = { deleting = false },
        )
    }
}

@Composable
private fun ColumnScope.ConversationList(vm: WhispersViewModel, conversations: List<Whispers.Conversation>, follow: FollowActionsViewModel = hiltViewModel()) {
    val scope = rememberSafeScope()
    var login by rememberSaveable { mutableStateOf("") }
    var problem by remember { mutableStateOf<String?>(null) }
    val notFound = stringResource(R.string.whispers_no_such_user)
    val start: () -> Unit = {
        scope.launch {
            val user = vm.find(login)
            if (user == null) problem = notFound
            else {
                login = ""
                vm.whispers.openWith(user.id, user.login, user.displayName)
            }
        }
    }
    Row(Modifier.padding(start = 16.dp, end = 4.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        OutlinedTextField(
            login, { login = it.take(25); problem = null },
            shape = RoundedCornerShape(26.dp),
            colors = pillColors(),
            placeholder = { Text(stringResource(R.string.whispers_new)) },
            singleLine = true,
            isError = problem != null,
            supportingText = problem?.let { { Text(it) } },
            keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, imeAction = ImeAction.Go),
            keyboardActions = KeyboardActions(onGo = { if (login.isNotBlank()) start() }),
            modifier = Modifier.weight(1f),
        )
        IconButton(enabled = login.isNotBlank(), onClick = start) { Icon(Icons.AutoMirrored.Filled.Send, stringResource(R.string.whispers_start)) }
    }
    HistoryStatusRow(vm)
    if (conversations.isEmpty()) {
        EmptyState(Icons.Default.Mail, null, stringResource(R.string.whispers_empty))
    }
    val avatars by follow.avatarUrls.collectAsStateWithLifecycle()
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(horizontal = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        items(conversations, key = { it.userId }) { c ->
            LaunchedEffect(c.userId) { follow.wantAvatar(c.userId, c.login) }
            val last = c.lines.lastOrNull()
            ChannelRow(
                name = c.displayName.ifBlank { c.login },
                line = last?.let { (if (it.fromMe) stringResource(R.string.whispers_you) + " " else "") + it.text },
                avatarUrl = avatars[c.userId],
                onClick = { vm.whispers.openWith(c.userId, c.login, c.displayName) },
            ) {
                Column(Modifier.padding(end = 4.dp), horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (last != null) Text(whenShort(last.atMs), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (c.unread > 0) {
                        Badge(containerColor = MaterialTheme.colorScheme.primary, contentColor = MaterialTheme.colorScheme.onPrimary) { Text(c.unread.toString()) }
                    }
                }
            }
        }
    }
}

/** The time today, the date before. */
@Composable
private fun whenShort(ms: Long): String {
    val context = LocalContext.current
    return if (DateUtils.isToday(ms)) AppDateTime.time(context, ms) else AppDateTime.dayAndDate(context, ms)
}

/** A box like the chat's: filled and round, an outline only while typing. */
@Composable
private fun pillColors() = OutlinedTextFieldDefaults.colors(
    unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
    focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
    unfocusedBorderColor = Color.Transparent,
)

@Composable
private fun ColumnScope.ConversationView(vm: WhispersViewModel, userId: String, c: Whispers.Conversation?) {
    BackHandler { vm.whispers.openList() }
    DisposableEffect(userId) {
        vm.whispers.openConversation = userId
        onDispose { if (vm.whispers.openConversation == userId) vm.whispers.openConversation = null }
    }
    LaunchedEffect(userId, c?.unread) { vm.whispers.markRead(userId) }
    val scope = rememberSafeScope()
    var text by rememberSaveable(userId) { mutableStateOf("") }
    var sending by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
    val lines = c?.lines.orEmpty()
    val older by vm.whispers.older.collectAsStateWithLifecycle()
    val list = rememberLazyListState()
    // The first and last line shown: a new last line scrolls to the bottom, older lines put above keep the view still.
    val seen = remember(userId) { arrayOfNulls<Whispers.Line>(2) }
    LaunchedEffect(lines) {
        val (prevFirst, prevLast) = seen
        seen[0] = lines.firstOrNull(); seen[1] = lines.lastOrNull()
        if (lines.isEmpty()) return@LaunchedEffect
        if (lines.last() != prevLast) list.animateScrollToItem(lines.size) // after the older-history row
        else if (prevFirst != null && lines.first() != prevFirst) {
            val added = lines.indexOf(prevFirst)
            if (added > 0) list.scrollToItem(list.firstVisibleItemIndex + added, list.firstVisibleItemScrollOffset)
        }
    }
    val context = LocalContext.current
    LazyColumn(
        Modifier.weight(1f).fillMaxWidth(),
        state = list,
        contentPadding = PaddingValues(12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp, Alignment.Bottom), // a short one sits by its box
    ) {
        item { OlderRow(older[userId], onLoad = { vm.whispers.loadOlder(userId) }) }
        itemsIndexed(lines) { i, line ->
            if (i == 0 || line.atMs - lines[i - 1].atMs > TIME_GAP_MS) {
                Text(
                    AppDateTime.dayAndDate(context, line.atMs) + " " + AppDateTime.time(context, line.atMs),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                )
            }
            Box(Modifier.fillMaxWidth(), contentAlignment = if (line.fromMe) Alignment.CenterEnd else Alignment.CenterStart) {
                Text(
                    line.text,
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (line.fromMe) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.widthIn(max = 300.dp)
                        .background(
                            if (line.fromMe) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh,
                            MaterialTheme.shapes.medium,
                        )
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                )
            }
        }
    }
    CommandQuestionDialog(vm.questions)
    problem?.let {
        Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(horizontal = 16.dp))
    }
    Row(Modifier.padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
        OutlinedTextField(
            text, { text = it.take(10_000); problem = null },
            shape = RoundedCornerShape(26.dp),
            colors = pillColors(),
            placeholder = { Text(stringResource(R.string.whispers_hint)) },
            maxLines = 4,
            modifier = Modifier.weight(1f),
        )
        IconButton(
            enabled = text.isNotBlank() && !sending,
            onClick = {
                // Looked at here too: a second tap can come before the button is drawn as off.
                val toSend = text.trim()
                if (!sending && toSend.isNotEmpty()) {
                    sending = true
                    scope.launch {
                        try {
                            when (val result = vm.whispers.send(userId, toSend, vm.questions::ask)) {
                                Whispers.SendResult.Sent -> text = ""
                                Whispers.SendResult.Kept -> Unit
                                is Whispers.SendResult.Failed -> problem = result.reason
                            }
                        } finally {
                            sending = false
                        }
                    }
                }
            },
        ) { Icon(Icons.AutoMirrored.Filled.Send, stringResource(R.string.whispers_send)) }
    }
}

/** Where the conversation list stands with Twitch's history: reading, or why it can't be read. */
@Composable
private fun HistoryStatusRow(vm: WhispersViewModel) {
    val status by vm.whispers.historyStatus.collectAsStateWithLifecycle()
    when (val s = status) {
        Whispers.HistoryStatus.Loading -> LinearProgressIndicator(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp))
        Whispers.HistoryStatus.NeedsWebLogin -> StatusText(stringResource(R.string.whispers_history_web_login), retry = null)
        is Whispers.HistoryStatus.OtherAccount -> StatusText(stringResource(R.string.whispers_history_other_account), retry = null)
        is Whispers.HistoryStatus.Failed ->
            StatusText(stringResource(R.string.whispers_history_failed, s.reason), retry = { vm.whispers.refreshHistory(force = true) })
        else -> Unit
    }
}

@Composable
private fun StatusText(text: String, retry: (() -> Unit)?) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(
            text,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
        )
        if (retry != null) TextButton(onClick = retry) { Text(stringResource(R.string.try_again)) }
    }
}

/** Above a conversation: a button for its older whispers on Twitch, while there are more. */
@Composable
private fun OlderRow(older: Whispers.Older?, onLoad: () -> Unit) {
    if (older?.cursor == null) return
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        if (older.loading) CircularProgressIndicator(Modifier.padding(8.dp).size(24.dp), strokeWidth = 2.dp)
        else TextButton(onClick = onLoad) { Text(stringResource(R.string.whispers_load_older)) }
        older.error?.let {
            Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.Center)
        }
    }
}

private const val TIME_GAP_MS = 60 * 60_000L

/** The home screen menu's Whispers entry, with the unread count. */
@Composable
fun WhispersMenuItem(vm: WhispersViewModel = hiltViewModel(), close: () -> Unit) {
    val unread by vm.whispers.unread.collectAsStateWithLifecycle(0)
    AppMenuItem(
        text = { Text(stringResource(R.string.whispers_title) + if (unread > 0) " ($unread)" else "") },
        leadingIcon = { Icon(Icons.Default.Mail, null) },
        onClick = { close(); vm.whispers.openList() },
    )
}

/** A user card's Whisper action. */
@Composable
internal fun RowScope.WhisperAction(userId: String, login: String, onDone: () -> Unit, vm: WhispersViewModel = hiltViewModel()) {
    CardAction(Icons.Default.Mail, stringResource(R.string.whispers_card_action), onClick = { onDone(); vm.whispers.openWith(userId, login, login) })
}
