package app.ultraviolet.ui.mod

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.ultraviolet.R
import app.ultraviolet.mod.AllQueues
import app.ultraviolet.mod.ChannelModFeed
import app.ultraviolet.mod.ModActions
import app.ultraviolet.mod.ModFeeds
import app.ultraviolet.mod.ModResult
import app.ultraviolet.mod.ModRoles
import app.ultraviolet.mod.QueueItem
import app.ultraviolet.mod.QueueKind
import app.ultraviolet.session.SessionStore
import app.ultraviolet.twitch.catching
import app.ultraviolet.twitch.helix.HelixClient
import app.ultraviolet.twitch.helix.Suspicion
import app.ultraviolet.twitch.helix.UnbanRequest
import app.ultraviolet.twitch.moderation.ModEvent
import app.ultraviolet.twitch.orElse
import app.ultraviolet.ui.common.Avatar
import app.ultraviolet.ui.common.BackTopBar
import app.ultraviolet.ui.common.ChipRow
import app.ultraviolet.ui.common.EmptyState
import app.ultraviolet.ui.common.ErrorNote
import app.ultraviolet.ui.follow.FollowActionsViewModel
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import javax.inject.Inject

/** The queues of all channels the user moderates, in one list. */
@Serializable data object AllQueuesRoute

data class AllQueuesState(
    /** Everything that waits, newest first. */
    val items: List<QueueItem> = emptyList(),
    /** The channels listened to, by ID. */
    val channels: Map<String, ModChannelItem> = emptyMap(),
    /** How many of them Twitch has confirmed. */
    val connected: Int = 0,
    /** Channels the user moderates that aren't listened to: there are too many. */
    val leftOut: Int = 0,
    /** Names of channels Twitch refused something for. */
    val refused: List<String> = emptyList(),
    val loading: Boolean = true,
    val error: String? = null,
)

/**
 * Listens to the queues of all channels the user moderates while the screen is open (through [ModFeeds], so a channel's own
 * screen shows the same): their own, the live ones, then the rest, up to [AllQueues.MAX_CHANNELS].
 */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class AllQueuesViewModel @Inject constructor(
    private val roles: ModRoles,
    private val helix: HelixClient,
    private val session: SessionStore,
    private val feeds: ModFeeds,
    private val actions: ModActions,
) : ViewModel() {
    private data class Followed(val channels: List<ModChannelItem> = emptyList(), val leftOut: Int = 0, val loading: Boolean = true, val error: String? = null)

    private val followed = MutableStateFlow(Followed())
    private val jobs = HashMap<String, Job>()
    /** Suspicious users' messages put away. */
    private val seen = MutableStateFlow<Set<String>>(emptySet())
    /** Those being answered: a second tap before Twitch's answer would only bring an error. */
    private val resolving = HashSet<String>()

    private val snacks = ModSnacks()
    val snackbar: Flow<ModSnack> = snacks.flow

    val state: StateFlow<AllQueuesState> = followed.flatMapLatest { f ->
        val all: Flow<Map<String, ChannelModFeed>> = if (f.channels.isEmpty()) flowOf(emptyMap())
        else combine(f.channels.map { c -> feeds.state(c.id).map { c.id to it } }) { it.toMap() }
        combine(all, seen) { byId, put ->
            AllQueuesState(
                items = AllQueues.merge(byId, put),
                channels = f.channels.associateBy { it.id },
                connected = byId.values.count { it.connected },
                leftOut = f.leftOut,
                refused = f.channels.filter { byId[it.id]?.problems?.isNotEmpty() == true }.map { it.name },
                loading = f.loading,
                error = f.error,
            )
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), AllQueuesState())

    init {
        // What the phone knows first, then Twitch's list and who is live.
        viewModelScope.launch {
            follow(roles.channelsNow().map { it.channelId to it.login to it.name }, live = emptyMap(), loading = true)
            load()
        }
    }

    fun refresh() {
        viewModelScope.launch { load() }
        followed.value.channels.forEach { feeds.reloadUnbanRequests(it.id) }
    }

    private suspend fun load() {
        followed.update { it.copy(loading = true, error = null) }
        val error = catching {
            roles.refresh()
            null
        }.orElse { it.message ?: it.toString() }
        val rows = roles.channelsNow()
        val live = catching {
            rows.map { it.channelId }.chunked(100).flatMap { helix.getStreams(userIds = it) }.associate { it.userId to it.viewerCount }
        }.orElse { emptyMap() }
        follow(rows.map { it.channelId to it.login to it.name }, live, loading = false, error)
    }

    private fun follow(others: List<Pair<Pair<String, String>, String>>, live: Map<String, Int>, loading: Boolean, error: String? = null) {
        val own = session.account?.let { ModChannelItem(it.userId, it.login, it.displayName, own = true, stream = null) }
        val rest = others.map { (who, name) -> ModChannelItem(who.first, who.second, name, own = false, stream = null) }
            .filter { it.id != own?.id }
            .sortedWith(compareByDescending<ModChannelItem> { live[it.id] ?: -1 }.thenBy { it.login })
        val all = listOfNotNull(own) + rest
        val chosen = all.take(AllQueues.MAX_CHANNELS)
        val ids = chosen.mapTo(HashSet()) { it.id }
        (jobs.keys - ids).forEach { jobs.remove(it)?.cancel() }
        for (id in ids) jobs.getOrPut(id) { viewModelScope.launch { feeds.follow(id, queuesOnly = true) } }
        followed.value = Followed(chosen, all.size - chosen.size, loading, error)
    }

    private fun once(key: String, block: suspend () -> Unit) {
        if (!resolving.add(key)) return
        viewModelScope.launch {
            try {
                block()
            } finally {
                resolving -= key
            }
        }
    }

    fun resolveAutoMod(item: ModEvent.AutoModHeld, allow: Boolean) = once(item.messageId) {
        val r = feeds.resolveAutoMod(item, allow)
        if (r is ModResult.Failed) snacks.failed(r.error, R.string.mod_automod_failed)
    }

    fun resolveUnbanRequest(channelId: String, request: UnbanRequest, approve: Boolean, note: String) = once(request.id) {
        snacks.report(
            feeds.resolveUnbanRequest(channelId, request, approve, note),
            ModText.Res(if (approve) R.string.mod_unban_request_approved else R.string.mod_unban_request_denied, listOf(request.userName.ifBlank { request.userLogin })),
            R.string.mod_unban_request_failed,
        )
    }

    fun ban(s: ModEvent.SuspiciousMessage, reason: String) = once(s.channelId + s.user.id) {
        val name = s.user.display
        val result = actions.ban(s.channelId, s.user.id, name, reason)
        if (result is ModResult.Ok) putAway(s)
        snacks.report(result, ModText.Res(R.string.mod_banned, listOf(name)), R.string.mod_ban_failed, undo = {
            viewModelScope.launch {
                snacks.report(actions.unban(s.channelId, s.user.id), ModText.Res(R.string.mod_unbanned, listOf(name)), R.string.mod_unban_failed)
            }
        })
    }

    fun setSuspicion(s: ModEvent.SuspiciousMessage, suspicion: Suspicion?) = once(s.channelId + s.user.id) {
        snacks.report(feeds.setSuspicion(s.channelId, s.user.id, suspicion), suspicionText(s.user.display, suspicion), R.string.mod_suspicion_failed)
    }

    /** Out of the list until the user writes again. */
    fun putAway(s: ModEvent.SuspiciousMessage) = seen.update { it + s.messageId }
}

@Composable
fun AllQueuesScreen(
    onBack: () -> Unit,
    openChat: (String) -> Unit,
    vm: AllQueuesViewModel = hiltViewModel(),
    follow: FollowActionsViewModel = hiltViewModel(),
) {
    val state by vm.state.collectAsStateWithLifecycle()
    val avatars by follow.avatarUrls.collectAsStateWithLifecycle()
    var only by rememberSaveable { mutableStateOf<QueueKind?>(null) }
    var unbanDecision by remember { mutableStateOf<Pair<QueueItem.Unban, Boolean>?>(null) }
    var banTarget by remember { mutableStateOf<ModEvent.SuspiciousMessage?>(null) }
    val counts = remember(state.items) { state.items.groupingBy { it.kind }.eachCount() }
    val items = remember(state.items, only) { if (only == null) state.items else state.items.filter { it.kind == only } }

    Scaffold(
        topBar = {
            BackTopBar(stringResource(R.string.mod_all_queues), onBack = onBack) {
                IconButton(onClick = vm::refresh) { Icon(Icons.Default.Refresh, stringResource(R.string.refresh)) }
            }
        },
        snackbarHost = { ModSnackbarHost(vm.snackbar, closable = false) },
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize()) {
            ChipRow(Modifier.fillMaxWidth().padding(horizontal = 12.dp)) {
                FilterChip(only == null, onClick = { only = null }, label = { Text(stringResource(R.string.mod_all_queues_everything, state.items.size)) })
                QueueKind.entries.forEach { kind ->
                    FilterChip(only == kind, onClick = { only = if (only == kind) null else kind }, label = { Text(stringResource(kind.label, counts[kind] ?: 0)) })
                }
            }
            QueuesNote(state, vm::refresh)
            if (items.isEmpty()) {
                Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                    EmptyState(Icons.Default.Shield, null, stringResource(R.string.mod_all_queues_empty))
                }
            } else {
                LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(items, key = { it.key }, contentType = { it.kind }) { item ->
                        val channel = state.channels[item.channelId]
                        if (channel != null) LaunchedEffect(channel.id) { follow.wantAvatar(channel.id, channel.login) }
                        Card(Modifier.animateItem().fillMaxWidth()) {
                            Column(Modifier.padding(start = 12.dp, end = 12.dp, bottom = 12.dp, top = 4.dp)) {
                                if (channel != null) ChannelLine(channel, avatars[channel.id], item.kind, onClick = { openChat(channel.login) })
                                when (item) {
                                    is QueueItem.Held -> HeldMessage(item.item, vm::resolveAutoMod)
                                    is QueueItem.Unban -> UnbanRequestItem(item.request) { _, approve -> unbanDecision = item to approve }
                                    is QueueItem.Suspect -> {
                                        SuspiciousItem(item.message, onBan = { banTarget = item.message }, onMark = { vm.setSuspicion(item.message, it) }) {
                                            TextButton(onClick = { vm.putAway(item.message) }) { Text(stringResource(R.string.mod_all_queues_done)) }
                                        }
                                        if (item.count > 1) Text(
                                            pluralStringResource(R.plurals.mod_all_queues_messages, item.count, item.count),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.outline,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    unbanDecision?.let { (item, approve) ->
        val name = item.request.userName.ifBlank { item.request.userLogin }
        ReasonDialog(
            title = stringResource(if (approve) R.string.mod_unban_request_approve_title else R.string.mod_unban_request_deny_title, name),
            text = stringResource(R.string.mod_unban_request_note_text),
            confirm = stringResource(if (approve) R.string.mod_unban else R.string.mod_deny),
            reasonRequired = false,
            onDismiss = { unbanDecision = null },
            onConfirm = { note -> vm.resolveUnbanRequest(item.channelId, item.request, approve, note) },
        )
    }
    banTarget?.let { s -> BanDialog(s.user.display, onDismiss = { banTarget = null }) { reason -> vm.ban(s, reason) } }
}

private val QueueKind.label: Int
    get() = when (this) {
        QueueKind.AutoMod -> R.string.mod_all_queues_automod
        QueueKind.UnbanRequests -> R.string.mod_all_queues_unban
        QueueKind.Suspicious -> R.string.mod_all_queues_suspicious
    }

/** What isn't as it should be: still connecting, refused somewhere, channels left out, the list not refreshed. */
@Composable
private fun QueuesNote(state: AllQueuesState, onRetry: () -> Unit) {
    val total = state.channels.size
    @Composable
    fun line(text: String, color: Color = MaterialTheme.colorScheme.outline) =
        Text(text, style = MaterialTheme.typography.labelMedium, color = color, modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp))
    if (state.connected < total) line(stringResource(R.string.mod_all_queues_connecting, state.connected, total))
    if (state.leftOut > 0) line(pluralStringResource(R.plurals.mod_all_queues_left_out, state.leftOut, state.leftOut, total))
    if (state.refused.isNotEmpty()) line(stringResource(R.string.mod_all_queues_refused, state.refused.joinToString(", ")), MaterialTheme.colorScheme.error)
    state.error?.let { ErrorNote(stringResource(R.string.mod_list_failed, it), onRetry = onRetry, Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) }
}

/** Which channel a card is about, and what it is; a tap opens the channel. */
@Composable
private fun ChannelLine(channel: ModChannelItem, avatarUrl: String?, kind: QueueKind, onClick: () -> Unit) = Row(
    Modifier.fillMaxWidth().clip(MaterialTheme.shapes.small).clickable(onClickLabel = stringResource(R.string.mod_open_chat), onClick = onClick).padding(vertical = 8.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    Avatar(avatarUrl, 20.dp)
    Text(
        channel.name,
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.primary,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.padding(start = 6.dp).weight(1f),
    )
    Text(
        stringResource(
            when (kind) {
                QueueKind.AutoMod -> R.string.mod_all_queues_kind_automod
                QueueKind.UnbanRequests -> R.string.mod_all_queues_kind_unban
                QueueKind.Suspicious -> R.string.mod_all_queues_kind_suspicious
            },
        ),
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}
