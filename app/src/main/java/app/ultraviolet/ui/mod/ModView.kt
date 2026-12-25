package app.ultraviolet.ui.mod

import android.content.Context
import androidx.annotation.StringRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.LiveTv
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PrimaryScrollableTabRow
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.ultraviolet.R
import app.ultraviolet.mod.ChannelModFeed
import app.ultraviolet.mod.ModResult
import app.ultraviolet.mod.RemovedMessage
import app.ultraviolet.mod.db.StoredMessage
import app.ultraviolet.settings.AppDateTime
import app.ultraviolet.twitch.helix.UnbanRequest
import app.ultraviolet.twitch.moderation.ModEvent
import app.ultraviolet.twitch.moderation.ModLog
import app.ultraviolet.twitch.moderation.ModLogEntry
import app.ultraviolet.twitch.moderation.ModLogKind
import app.ultraviolet.twitch.moderation.UserRef
import app.ultraviolet.ui.common.BackTopBar
import app.ultraviolet.ui.common.ChipRow
import app.ultraviolet.ui.common.Loading
import app.ultraviolet.ui.common.QuietNote
import app.ultraviolet.ui.common.TextTab
import java.time.Instant
import java.time.ZoneId

// Everything a channel's moderators get to see, in tabs: what waits for an answer, what moderators did, what was removed
// and what was said. The page of a channel under Moderation, and a sheet over the channel's own chat.

enum class ModTab(@StringRes val label: Int) {
    AutoMod(R.string.mod_tab_automod),
    UnbanRequests(R.string.mod_tab_unban_requests),
    Suspicious(R.string.mod_tab_suspicious),
    Log(R.string.mod_tab_log),
    Removed(R.string.mod_tab_removed),
    Chat(R.string.mod_tab_chat),
}

/** One channel's page under Moderation: its mod bar and [ModView], live while the page is open. */
@Composable
fun ModChannelScreen(onBack: () -> Unit, openChat: (String) -> Unit, vm: ChannelModViewModel = hiltViewModel()) {
    val name by vm.name.collectAsStateWithLifecycle()
    var tab by rememberSaveable { mutableStateOf(ModTab.AutoMod) }
    Scaffold(
        topBar = {
            BackTopBar(name, onBack = onBack) {
                if (tab == ModTab.UnbanRequests) IconButton(onClick = vm::reloadUnbanRequests) { Icon(Icons.Default.Refresh, stringResource(R.string.refresh)) }
                IconButton(onClick = { openChat(vm.login) }) { Icon(Icons.Default.LiveTv, stringResource(R.string.mod_open_chat)) }
            }
        },
        snackbarHost = { ModSnackbarHost(vm.snackbar, closable = false) },
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize()) {
            ChannelModBar(vm, withViews = false)
            ModView(vm, tab, { tab = it }, Modifier.weight(1f))
        }
    }
    ChannelModDialogs(vm, cardExtras = {}, cardMessage = { StoredText(it) })
}

/** [ModView] over the channel's chat, opened at [tab]. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ModViewSheet(vm: ChannelModViewModel, tab: ModTab, onTab: (ModTab) -> Unit, onDismiss: () -> Unit) {
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        ModView(vm, tab, onTab, Modifier.fillMaxHeight(SHEET_HEIGHT))
    }
}

@Composable
fun ModView(vm: ChannelModViewModel, tab: ModTab, onTab: (ModTab) -> Unit, modifier: Modifier = Modifier) {
    val feed by vm.feed.collectAsStateWithLifecycle()
    var banTarget by remember { mutableStateOf<ModEvent.SuspiciousMessage?>(null) }
    val openCard = { user: UserRef -> vm.openUserCard(user.id, user.login, user.display) }

    Column(modifier.fillMaxWidth()) {
        PrimaryScrollableTabRow(selectedTabIndex = tab.ordinal, edgePadding = 8.dp, containerColor = Color.Transparent) {
            ModTab.entries.forEach { t ->
                val count = when (t) {
                    ModTab.AutoMod -> feed.autoMod.size
                    ModTab.UnbanRequests -> feed.unbanRequests.size
                    ModTab.Suspicious -> feed.suspicious.size
                    ModTab.Log, ModTab.Removed, ModTab.Chat -> 0
                }
                TextTab(t.label, tab == t, count) { onTab(t) }
            }
        }
        FeedNotes(feed)
        when (tab) {
            ModTab.AutoMod -> AutoModQueue(feed.autoMod, vm::resolveAutoMod, onUser = openCard)
            ModTab.UnbanRequests -> UnbanRequestsTab(vm, feed)
            ModTab.Suspicious -> SuspiciousList(
                feed.suspicious,
                onBan = { banTarget = it },
                onMark = { s, to -> vm.setSuspicion(s.user.id, s.user.display, to) },
                onUser = openCard,
            )
            ModTab.Log -> LogTab(vm, openCard)
            ModTab.Removed -> RemovedTab(vm)
            ModTab.Chat -> ChatTab(vm)
        }
    }

    banTarget?.let { s ->
        BanDialog(s.user.display, onDismiss = { banTarget = null }) { reason -> vm.ban(s.user.id, s.user.display, reason) }
    }
}

/** Still connecting, or what Twitch doesn't let this login see. */
@Composable
private fun FeedNotes(feed: ChannelModFeed) {
    if (!feed.connected) {
        Text(
            stringResource(R.string.mod_feed_connecting),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.outline,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
        )
    }
    feed.problems.takeIf { it.isNotEmpty() }?.let { problems ->
        Text(
            stringResource(R.string.mod_feed_problems, problems.entries.joinToString("; ") { "${it.key}: ${it.value}" }),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.error,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
        )
    }
}

/** The unban requests that wait, and those that were answered. */
@Composable
private fun UnbanRequestsTab(vm: ChannelModViewModel, feed: ChannelModFeed) {
    var status by rememberSaveable { mutableStateOf<String?>(null) }
    var decision by remember { mutableStateOf<Pair<UnbanRequest, Boolean>?>(null) }
    val answered by vm.answeredRequests.collectAsStateWithLifecycle()
    val openCard = { r: UnbanRequest -> vm.openUserCard(r.userId, r.userLogin, r.userName.ifBlank { r.userLogin }) }

    ChipRow(Modifier.fillMaxWidth().padding(horizontal = 12.dp)) {
        listOf(null to R.string.mod_requests_pending, "approved" to R.string.mod_requests_approved, "denied" to R.string.mod_requests_denied).forEach { (s, label) ->
            FilterChip(status == s, onClick = { status = s }, label = { Text(stringResource(label)) })
        }
    }
    val shown = status
    if (shown == null) {
        UnbanRequestQueue(feed.unbanRequests, feed.unbanRequestsLoaded, onResolve = { r, approve -> decision = r to approve }, onUser = openCard)
    } else {
        val list = answered[shown]
        LaunchedEffect(shown, list == null) { if (list == null) vm.loadAnsweredRequests(shown) }
        when (list) {
            null -> Loading()
            is ModResult.Failed -> QuietNote(describe(LocalContext.current, list.error)) { vm.loadAnsweredRequests(shown) }
            is ModResult.Ok ->
                if (list.value.isEmpty()) QuietNote(stringResource(R.string.mod_requests_none))
                else UnbanRequestQueue(list.value, loaded = true, onResolve = null, onUser = openCard)
        }
    }

    decision?.let { (request, approve) ->
        UnbanDecisionDialog(request, approve, onDismiss = { decision = null }) { note -> vm.resolveUnbanRequest(request, approve, note) }
    }
}

/** What moderators, AutoMod and Twitch did here, newest first. */
@Composable
private fun LogTab(vm: ChannelModViewModel, onUser: (UserRef) -> Unit) {
    val context = LocalContext.current
    val log by vm.log.collectAsStateWithLifecycle()
    var kind by rememberSaveable { mutableStateOf<ModLogKind?>(null) }
    ChipRow(Modifier.fillMaxWidth().padding(horizontal = 12.dp)) {
        FilterChip(kind == null, onClick = { kind = null }, label = { Text(stringResource(R.string.mod_log_all)) })
        ModLogKind.entries.forEach { k ->
            val label = when (k) {
                ModLogKind.Users -> R.string.mod_log_users
                ModLogKind.Messages -> R.string.mod_log_messages
                ModLogKind.AutoMod -> R.string.mod_log_automod
                ModLogKind.Channel -> R.string.mod_log_channel
            }
            FilterChip(kind == k, onClick = { kind = if (kind == k) null else k }, label = { Text(stringResource(label)) })
        }
    }
    val shown = remember(log, kind) { log?.let { l -> if (kind == null) l else l.copy(items = l.items.filter { it.kind == kind }) } }
    LiveList(shown, { it.id }, stringResource(R.string.mod_log_none), vm::moreLog) { entry ->
        val user = ModLog.about(entry.event)
        LogLine(context, entry, if (user != null) Modifier.clickable(onClickLabel = stringResource(R.string.mod_user_card)) { onUser(user) } else Modifier)
    }
}

/** An entry of the mod log: what happened, someone's words that go with it, and when. */
@Composable
internal fun LogLine(context: Context, entry: ModLogEntry, modifier: Modifier = Modifier, side: Dp = 16.dp) {
    val (text, detail) = remember(entry) { ModLog.words(entry.event) { describeAction(context, it) } }
    ListLine(modifier, side) {
        Text(text, style = MaterialTheme.typography.bodyMedium)
        detail?.let { Text("“$it”", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        SmallText(timeText(context, entry.atMillis))
    }
}

/** The messages taken out of chat, with who did it. */
@Composable
private fun RemovedTab(vm: ChannelModViewModel) {
    val context = LocalContext.current
    val removed by vm.removed.collectAsStateWithLifecycle()
    LiveList(removed, { it.message.id }, stringResource(R.string.mod_removed_none), vm::moreRemoved) { r ->
        val m = r.message
        ListLine(Modifier.clickable(onClickLabel = stringResource(R.string.mod_user_card)) { vm.openUserCard(m.userId, m.login, m.displayName) }) {
            NameAndText(m)
            SmallText(removalText(context, r) + " · " + timeText(context, r.atMillis))
        }
    }
}

/** Who or what removed a message, as far as it is known. */
private fun removalText(context: Context, r: RemovedMessage): String {
    val action = r.removal?.event as? ModEvent.Action ?: return context.getString(R.string.mod_removed)
    return if (action.action.endsWith("delete")) context.getString(R.string.mod_removed_by, action.moderator.display) else describeAction(context, action)
}

/** The channel's chat as this phone kept it, to look something up. */
@Composable
private fun ChatTab(vm: ChannelModViewModel) {
    val context = LocalContext.current
    val chat by vm.chatLog.collectAsStateWithLifecycle()
    var query by rememberSaveable { mutableStateOf("") }
    LaunchedEffect(query) { vm.searchChat(query) }
    OutlinedTextField(
        query, { query = it.take(100) },
        placeholder = { Text(stringResource(R.string.mod_chat_search)) },
        leadingIcon = { Icon(Icons.Default.Search, null) },
        trailingIcon = if (query.isEmpty()) null else ({ IconButton(onClick = { query = "" }) { Icon(Icons.Default.Close, stringResource(R.string.mod_chat_search_clear)) } }),
        singleLine = true,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
    )
    LiveList(
        chat, { it.id },
        stringResource(if (query.isBlank()) R.string.mod_chat_none else R.string.mod_chat_not_found),
        vm::moreChatLog,
    ) { m ->
        ListLine(Modifier.clickable(onClickLabel = stringResource(R.string.mod_user_card)) { vm.openUserCard(m) }) {
            NameAndText(m)
            SmallText(if (m.deleted) stringResource(R.string.mod_removed) + " · " + timeText(context, m.sentAt) else timeText(context, m.sentAt), m.deleted)
        }
    }
}

/**
 * [list] newest first, still growing at the top: who is at the top stays there and sees what comes in, who scrolled down
 * stays where they are. [onMore] reads older ones.
 */
@Composable
private fun <T : Any> LiveList(list: ModList<T>?, key: (T) -> String, empty: String, onMore: () -> Unit, content: @Composable (T) -> Unit) {
    if (list == null) return Loading()
    val state = rememberLazyListState()
    val atTop = Snapshot.withoutReadObservation { state.firstVisibleItemIndex == 0 && state.firstVisibleItemScrollOffset == 0 }
    if (atTop) SideEffect { state.requestScrollToItem(0) }
    LazyColumn(Modifier.fillMaxSize(), state, contentPadding = PaddingValues(vertical = 8.dp)) {
        if (list.items.isEmpty()) item(key = "none") { QuietNote(empty) }
        items(list.items, key = key) { content(it) }
        if (list.more) item(key = "more") { TextButton(onClick = onMore, modifier = Modifier.padding(horizontal = 8.dp)) { Text(stringResource(R.string.load_more)) } }
    }
}

@Composable
private fun ListLine(modifier: Modifier, side: Dp = 16.dp, content: @Composable ColumnScope.() -> Unit) =
    Column(modifier.fillMaxWidth().padding(horizontal = side, vertical = 6.dp), content = content)

@Composable
private fun SmallText(text: String, warn: Boolean = false) = Text(
    text,
    style = MaterialTheme.typography.labelSmall,
    color = if (warn) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
)

@Composable
private fun NameAndText(m: StoredMessage) = Text(
    buildAnnotatedString {
        withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(m.displayName.ifBlank { m.login }) }
        append(": ")
        append(m.text)
    },
    style = MaterialTheme.typography.bodyMedium,
)

/** A kept message's words, with a note when it was deleted. */
@Composable
internal fun StoredText(m: StoredMessage) {
    Text(m.text, style = MaterialTheme.typography.bodyMedium)
    if (m.deleted) SmallText(stringResource(R.string.mod_removed), warn = true)
}

/** The time of day, with the day before it unless it was today. */
internal fun timeText(context: Context, millis: Long): String {
    val zone = ZoneId.systemDefault()
    val time = AppDateTime.time(context, millis, seconds = true)
    val today = Instant.ofEpochMilli(millis).atZone(zone).toLocalDate() == Instant.now().atZone(zone).toLocalDate()
    return if (today) time else AppDateTime.dayAndDate(context, millis) + " " + time
}

/** Of the screen: tall enough for the lists, with the top of the stream still in sight. */
private const val SHEET_HEIGHT = 0.85f
