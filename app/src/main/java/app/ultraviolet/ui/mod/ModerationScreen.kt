package app.ultraviolet.ui.mod

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.LiveTv
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PrimaryScrollableTabRow
import androidx.compose.material3.Scaffold
import androidx.compose.material3.ScaffoldDefaults
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import androidx.navigation.NavGraphBuilder
import app.ultraviolet.ui.nav.cardScreen
import app.ultraviolet.R
import app.ultraviolet.twitch.helix.UnbanRequest
import app.ultraviolet.twitch.moderation.ModEvent
import app.ultraviolet.ui.ChannelRoute
import app.ultraviolet.ui.common.compactCount
import kotlinx.coroutines.flow.collectLatest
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
) {
    val state by vm.state.collectAsStateWithLifecycle()
    Scaffold(
        contentWindowInsets = if (embedded) WindowInsets(0) else ScaffoldDefaults.contentWindowInsets,
        topBar = {
            if (!embedded) TopAppBar(
                title = { Text(stringResource(R.string.moderation_title)) },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.back)) } },
                actions = { IconButton(onClick = vm::refresh) { Icon(Icons.Default.Refresh, stringResource(R.string.mod_refresh)) } },
            )
        },
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize()) {
            if (state.refreshing) LinearProgressIndicator(Modifier.padding(horizontal = 16.dp))
            state.error?.let {
                Text(stringResource(R.string.mod_list_failed, it), color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(16.dp))
            }
            LazyColumn(Modifier.fillMaxSize()) {
                items(state.channels, key = { it.id }) { c ->
                    Row(
                        Modifier.fillMaxWidth().clickable { openChannel(c) }.padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            Icons.Default.LiveTv,
                            null,
                            tint = if (c.stream != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.outline,
                        )
                        Column(Modifier.padding(start = 16.dp)) {
                            Text(c.name, style = MaterialTheme.typography.titleMedium)
                            Text(
                                when {
                                    c.stream != null -> stringResource(R.string.mod_channel_live, compactCount(c.stream.viewerCount), c.stream.gameName)
                                    c.own -> stringResource(R.string.mod_channel_own)
                                    else -> stringResource(R.string.mod_channel_offline)
                                },
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
                if (state.channels.size <= 1 && !state.refreshing) {
                    item { Text(stringResource(R.string.mod_no_channels), Modifier.padding(16.dp), style = MaterialTheme.typography.bodyMedium) }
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
    val host = remember { SnackbarHostState() }
    val context = LocalContext.current
    val undo = stringResource(R.string.mod_undo)
    LaunchedEffect(vm) {
        vm.snackbar.collectLatest { snack ->
            val r = host.showSnackbar(
                snack.text.resolve(context),
                actionLabel = if (snack.undo != null) undo else null,
                duration = if (snack.undo != null) SnackbarDuration.Long else SnackbarDuration.Short,
            )
            if (r == SnackbarResult.ActionPerformed) snack.undo?.invoke()
        }
    }
    var unbanDecision by remember { mutableStateOf<Pair<UnbanRequest, Boolean>?>(null) }
    var banTarget by remember { mutableStateOf<ModEvent.SuspiciousMessage?>(null) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(vm.route.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.back)) } },
                actions = {
                    IconButton(onClick = { openChat(vm.route.login) }) { Icon(Icons.Default.LiveTv, stringResource(R.string.mod_open_chat)) }
                    if (tab == 1) IconButton(onClick = vm::reloadUnbanRequests) { Icon(Icons.Default.Refresh, stringResource(R.string.mod_refresh)) }
                },
            )
        },
        snackbarHost = { SnackbarHost(host) },
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize()) {
            val tabs = listOf(
                stringResource(R.string.mod_tab_automod) to feed.autoMod.size,
                stringResource(R.string.mod_tab_unban_requests) to feed.unbanRequests.size,
                stringResource(R.string.mod_tab_log) to 0,
                stringResource(R.string.mod_tab_suspicious) to feed.suspicious.size,
            )
            PrimaryScrollableTabRow(selectedTabIndex = tab, edgePadding = 8.dp) {
                tabs.forEachIndexed { i, (title, count) ->
                    Tab(
                        selected = tab == i,
                        onClick = { tab = i },
                        text = {
                            if (count > 0) {
                                BadgedBox(badge = { Badge { Text(count.toString()) } }) { Text(title, Modifier.padding(end = 10.dp)) }
                            } else {
                                Text(title)
                            }
                        },
                    )
                }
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
                    else -> SuspiciousList(feed.suspicious, onBan = { banTarget = it })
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
            onConfirm = { note -> unbanDecision = null; vm.resolveUnbanRequest(request, approve, note.ifBlank { null }) },
        )
    }
    banTarget?.let { s ->
        ReasonDialog(
            title = stringResource(R.string.mod_ban_confirm_title, s.user.display),
            text = stringResource(R.string.mod_ban_confirm_text),
            confirm = stringResource(R.string.mod_ban),
            reasonRequired = false,
            onDismiss = { banTarget = null },
            onConfirm = { reason -> banTarget = null; vm.ban(s.user.id, s.user.display, reason.ifBlank { null }) },
        )
    }
}
