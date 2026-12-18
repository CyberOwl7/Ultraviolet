package app.ultraviolet.ui.whispers

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Mail
import androidx.compose.material3.Badge
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.TextButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.ultraviolet.R
import app.ultraviolet.settings.AppDateTime
import app.ultraviolet.twitch.catching
import app.ultraviolet.twitch.helix.HelixClient
import app.ultraviolet.whispers.Whispers
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class WhispersViewModel @Inject constructor(val whispers: Whispers, private val helix: HelixClient) : ViewModel() {
    /** A new conversation by login: the user, or null when there's no such user. */
    suspend fun find(login: String): app.ultraviolet.twitch.helix.User? =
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
    Dialog(
        onDismissRequest = vm.whispers::close,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().imePadding()) {
                if (current.isEmpty()) ConversationList(vm) else ConversationView(vm, current)
            }
        }
    }
}

@Composable
private fun ColumnScope.ConversationList(vm: WhispersViewModel) {
    val conversations by vm.whispers.conversations.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var login by rememberSaveable { mutableStateOf("") }
    var problem by remember { mutableStateOf<String?>(null) }
    val notFound = stringResource(R.string.whispers_no_such_user)
    TopRow(stringResource(R.string.whispers_title), onBack = null, onClose = vm.whispers::close)
    Row(Modifier.padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        OutlinedTextField(
            login, { login = it.take(25); problem = null },
            label = { Text(stringResource(R.string.whispers_new)) },
            singleLine = true,
            isError = problem != null,
            supportingText = problem?.let { { Text(it) } },
            modifier = Modifier.weight(1f),
        )
        IconButton(
            enabled = login.isNotBlank(),
            onClick = {
                scope.launch {
                    val user = vm.find(login)
                    if (user == null) problem = notFound
                    else {
                        login = ""
                        vm.whispers.openWith(user.id, user.login, user.displayName)
                    }
                }
            },
        ) { Icon(Icons.AutoMirrored.Filled.Send, stringResource(R.string.whispers_start)) }
    }
    HistoryStatusRow(vm)
    if (conversations.isEmpty()) {
        Text(
            stringResource(R.string.whispers_empty),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(16.dp),
        )
    }
    LazyColumn(Modifier.fillMaxSize()) {
        items(conversations, key = { it.userId }) { c ->
            Row(
                Modifier.fillMaxWidth().clickable { vm.whispers.openWith(c.userId, c.login, c.displayName) }.padding(horizontal = 16.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(c.displayName.ifBlank { c.login }, style = MaterialTheme.typography.titleSmall)
                    c.lines.lastOrNull()?.let { last ->
                        Text(
                            (if (last.fromMe) stringResource(R.string.whispers_you) + " " else "") + last.text,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                if (c.unread > 0) Badge { Text(c.unread.toString()) }
            }
            HorizontalDivider()
        }
    }
}

@Composable
private fun ColumnScope.ConversationView(vm: WhispersViewModel, userId: String) {
    val conversations by vm.whispers.conversations.collectAsStateWithLifecycle()
    val c = conversations.firstOrNull { it.userId == userId }
    BackHandler { vm.whispers.openList() }
    DisposableEffect(userId) {
        vm.whispers.openConversation = userId
        onDispose { if (vm.whispers.openConversation == userId) vm.whispers.openConversation = null }
    }
    LaunchedEffect(userId, c?.unread) { vm.whispers.markRead(userId) }
    val scope = rememberCoroutineScope()
    var text by rememberSaveable(userId) { mutableStateOf("") }
    var sending by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.weight(1f)) { TopRow(c?.displayName?.ifBlank { c.login } ?: "", onBack = vm.whispers::openList, onClose = vm.whispers::close) }
        IconButton(onClick = { vm.whispers.delete(userId); vm.whispers.openList() }) {
            Icon(Icons.Default.Delete, stringResource(R.string.whispers_delete))
        }
    }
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
        verticalArrangement = Arrangement.spacedBy(6.dp),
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
                            RoundedCornerShape(12.dp),
                        )
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                )
            }
        }
    }
    problem?.let {
        Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(horizontal = 16.dp))
    }
    Row(Modifier.padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
        OutlinedTextField(
            text, { text = it.take(10_000); problem = null },
            placeholder = { Text(stringResource(R.string.whispers_hint)) },
            maxLines = 4,
            modifier = Modifier.weight(1f),
        )
        IconButton(
            enabled = text.isNotBlank() && !sending,
            onClick = {
                val toSend = text.trim()
                sending = true
                scope.launch {
                    val error = vm.whispers.send(userId, toSend)
                    sending = false
                    if (error == null) text = "" else problem = error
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
        if (retry != null) TextButton(onClick = retry) { Text(stringResource(R.string.whispers_history_retry)) }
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

@Composable
private fun TopRow(title: String, onBack: (() -> Unit)?, onClose: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
        if (onBack != null) IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.whispers_back)) }
        Text(
            title,
            style = MaterialTheme.typography.titleLarge,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f).padding(start = if (onBack == null) 12.dp else 0.dp),
        )
        IconButton(onClick = onClose) { Icon(Icons.Default.Close, stringResource(R.string.whispers_close)) }
    }
}

/** The home screen menu's Whispers entry, with the unread count. */
@Composable
fun WhispersMenuItem(vm: WhispersViewModel = hiltViewModel(), close: () -> Unit) {
    val unread by vm.whispers.unread.collectAsStateWithLifecycle(0)
    app.ultraviolet.ui.common.AppMenuItem(
        text = { Text(stringResource(R.string.whispers_title) + if (unread > 0) " ($unread)" else "") },
        leadingIcon = { Icon(Icons.Default.Mail, null) },
        onClick = { close(); vm.whispers.openList() },
    )
}

/** A user card's Whisper chip. */
@Composable
fun WhisperChip(userId: String, login: String, onDone: () -> Unit, vm: WhispersViewModel = hiltViewModel()) {
    androidx.compose.material3.AssistChip(
        onClick = { onDone(); vm.whispers.openWith(userId, login, login) },
        label = { Text(stringResource(R.string.whispers_card_action)) },
    )
}
