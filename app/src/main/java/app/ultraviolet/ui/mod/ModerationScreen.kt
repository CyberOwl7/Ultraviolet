package app.ultraviolet.ui.mod

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AllInbox
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.ScaffoldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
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
import app.ultraviolet.ui.common.ReadingList
import app.ultraviolet.ui.common.ToTopEffect
import app.ultraviolet.ui.follow.FollowActionsViewModel
import app.ultraviolet.ui.home.HomeSection
import app.ultraviolet.ui.nav.LocalAppActions
import app.ultraviolet.ui.nav.cardScreen
import app.ultraviolet.R
import app.ultraviolet.ui.ChannelRoute
import app.ultraviolet.ui.common.BackTopBar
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
            ReadingList(Modifier.fillMaxSize(), list, contentPadding = PaddingValues(8.dp)) {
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
                            // (The badge says that it is live.)
                            c.stream != null -> listOfNotNull(
                                stringResource(R.string.profile_viewers, compactCount(c.stream.viewerCount)), c.stream.gameName.ifBlank { null },
                            ).joinToString(" · ")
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
