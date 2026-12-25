package app.ultraviolet.ui.mod

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AllInbox
import androidx.compose.material.icons.filled.LiveTv
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PrimaryScrollableTabRow
import androidx.compose.material3.Scaffold
import androidx.compose.material3.ScaffoldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import androidx.navigation.NavGraphBuilder
import app.ultraviolet.ui.common.ChannelRow
import app.ultraviolet.ui.common.EmptyState
import app.ultraviolet.ui.common.ErrorNote
import app.ultraviolet.ui.common.LiveBadge
import app.ultraviolet.ui.common.ToTopEffect
import app.ultraviolet.ui.follow.FollowActionsViewModel
import app.ultraviolet.ui.home.HomeSection
import app.ultraviolet.ui.nav.LocalAppActions
import app.ultraviolet.ui.nav.cardScreen
import app.ultraviolet.R
import app.ultraviolet.twitch.helix.UnbanRequest
import app.ultraviolet.twitch.moderation.ModEvent
import app.ultraviolet.ui.ChannelRoute
import app.ultraviolet.ui.common.BackTopBar
import app.ultraviolet.ui.common.TextTab
import app.ultraviolet.ui.common.compactCount
import kotlinx.serialization.Serializable

/** Moderation: the channels you moderate, their queues and tools. */
@Serializable data object ModerationRoute

/** This area's screens; called from AppNav, so new routes only touch this package. */
fun NavGraphBuilder.moderationGraph(nav: NavController) {
    cardScreen<ModerationRoute> {
        ModerationScreen(
            onBack = { nav.popBackStack() },
            openChannel = { nav.navigate(ModChannelRoute(it.id, it.login, it.name)) { launchSingleTop = true } },
        )
    }
    cardScreen<AllQueuesRoute> {
        AllQueuesScreen(
            onBack = { nav.popBackStack() },
            openChat = { login -> nav.navigate(ChannelRoute(login)) { launchSingleTop = true } },
        )
    }
    cardScreen<ModChannelRoute> {
        ModChannelScreen(
            onBack = { nav.popBackStack() },
            openChat = { login -> nav.navigate(ChannelRoute(login)) { launchSingleTop = true } },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ModerationScreen(
    onBack: () -> Unit,
    openChannel: (ModChannelItem) -> Unit,
    vm: ModerationViewModel = hiltViewModel(),
    /** Shown as a page of the start screen (its own top bar and refresh button cover this one's). */
    embedded: Boolean = false,
    follow: FollowActionsViewModel = hiltViewModel(),
) {
    val avatars by follow.avatarUrls.collectAsStateWithLifecycle()
    val state by vm.state.collectAsStateWithLifecycle()
    Scaffold(
        contentWindowInsets = if (embedded) WindowInsets(0) else ScaffoldDefaults.contentWindowInsets,
        topBar = {
            if (!embedded) BackTopBar(stringResource(R.string.moderation_title), onBack = onBack) { IconButton(onClick = vm::refresh) { Icon(Icons.Default.Refresh, stringResource(R.string.refresh)) } }
        },
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize()) {
            if (state.refreshing) LinearProgressIndicator(Modifier.padding(horizontal = 16.dp))
            state.error?.let {
                ErrorNote(stringResource(R.string.mod_list_failed, it), onRetry = vm::refresh, Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
            }
            val list = rememberLazyListState()
            if (embedded) ToTopEffect(HomeSection.Mod, list)
            LazyColumn(Modifier.fillMaxSize(), list, contentPadding = PaddingValues(8.dp)) {
                // With one channel, its own page has the same.
                if (state.channels.size > 1) item(key = "all") {
                    val openAll = LocalAppActions.current.openModQueues
                    ListItem(
                        headlineContent = { Text(stringResource(R.string.mod_all_queues)) },
                        supportingContent = { Text(stringResource(R.string.mod_all_queues_summary)) },
                        leadingContent = { Icon(Icons.Default.AllInbox, null, tint = MaterialTheme.colorScheme.primary) },
                        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                        modifier = Modifier.clip(MaterialTheme.shapes.medium).clickable(onClick = openAll),
                    )
                }
                items(state.channels, key = { it.id }) { c ->
                    LaunchedEffect(c.id) { follow.wantAvatar(c.id, c.login) }
                    ChannelRow(
                        c.name,
                        when {
                            c.stream != null -> stringResource(R.string.mod_channel_live, compactCount(c.stream.viewerCount), c.stream.gameName)
                            c.own -> stringResource(R.string.mod_channel_own)
                            else -> stringResource(R.string.mod_channel_offline)
                        },
                        avatars[c.id],
                        onClick = { openChannel(c) },
                        badges = { if (c.stream != null) LiveBadge() },
                    )
                }
                if (state.channels.size <= 1 && !state.refreshing && state.error == null) {
                    item { EmptyState(Icons.Default.Shield, null, stringResource(R.string.mod_no_channels)) }
                }
            }
        }
    }
}

/** One channel: AutoMod queue, unban requests, mod log and suspicious users, live while the screen is open. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ModChannelScreen(onBack: () -> Unit, openChat: (String) -> Unit, vm: ModQueueViewModel = hiltViewModel()) {
    val feed by vm.feed.collectAsStateWithLifecycle()
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var unbanDecision by remember { mutableStateOf<Pair<UnbanRequest, Boolean>?>(null) }
    var banTarget by remember { mutableStateOf<ModEvent.SuspiciousMessage?>(null) }

    Scaffold(
        topBar = {
            BackTopBar(vm.route.name, onBack = onBack) {
                IconButton(onClick = { openChat(vm.route.login) }) { Icon(Icons.Default.LiveTv, stringResource(R.string.mod_open_chat)) }
                if (tab == 1) IconButton(onClick = vm::reloadUnbanRequests) { Icon(Icons.Default.Refresh, stringResource(R.string.refresh)) }
            }
        },
        snackbarHost = { ModSnackbarHost(vm.snackbar, closable = false) },
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize()) {
            val tabs = listOf(
                R.string.mod_tab_automod to feed.autoMod.size,
                R.string.mod_tab_unban_requests to feed.unbanRequests.size,
                R.string.mod_tab_log to 0,
                R.string.mod_tab_suspicious to feed.suspicious.size,
            )
            PrimaryScrollableTabRow(selectedTabIndex = tab, edgePadding = 8.dp) {
                tabs.forEachIndexed { i, (title, count) -> TextTab(title, tab == i, count) { tab = i } }
            }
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
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
                when (tab) {
                    0 -> AutoModQueue(feed.autoMod, vm::resolveAutoMod)
                    1 -> UnbanRequestQueue(feed.unbanRequests, feed.unbanRequestsLoaded, onResolve = { r, approve -> unbanDecision = r to approve })
                    2 -> ModLog(feed.log)
                    else -> SuspiciousList(feed.suspicious, onBan = { banTarget = it }, onMark = { s, to -> vm.setSuspicion(s.user.id, s.user.display, to) })
                }
            }
        }
    }

    unbanDecision?.let { (request, approve) ->
        val name = request.userName.ifBlank { request.userLogin }
        ReasonDialog(
            title = stringResource(if (approve) R.string.mod_unban_request_approve_title else R.string.mod_unban_request_deny_title, name),
            text = stringResource(R.string.mod_unban_request_note_text),
            confirm = stringResource(if (approve) R.string.mod_unban else R.string.mod_deny),
            reasonRequired = false,
            onDismiss = { unbanDecision = null },
            onConfirm = { note -> vm.resolveUnbanRequest(request, approve, note) },
        )
    }
    banTarget?.let { s ->
        BanDialog(s.user.display, onDismiss = { banTarget = null }) { reason -> vm.ban(s.user.id, s.user.display, reason) }
    }
}
