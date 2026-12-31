package app.ultraviolet.ui.home

import android.content.Context
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bedtime
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.navigation.toRoute
import app.ultraviolet.R
import app.ultraviolet.background.screenScope
import app.ultraviolet.twitch.helix.HelixClient
import app.ultraviolet.twitch.helix.Stream
import app.ultraviolet.twitch.helix.getStreamsByGames
import app.ultraviolet.ui.common.BackTopBar
import app.ultraviolet.ui.common.EmptyState
import app.ultraviolet.ui.common.streamPlaceholders
import app.ultraviolet.ui.common.ErrorNote
import app.ultraviolet.ui.common.rememberStreamGrid
import app.ultraviolet.ui.common.NetworkDiagnostics
import app.ultraviolet.ui.common.Thumbnails
import app.ultraviolet.ui.follow.FollowActionsViewModel
import app.ultraviolet.ui.follow.FollowDialogs
import app.ultraviolet.ui.follow.rememberUnfollowConfirmation
import app.ultraviolet.ui.nav.LocalAppActions
import app.ultraviolet.ui.common.StreamGrid
import app.ultraviolet.ui.common.wideItem
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import javax.inject.Inject

/** Live streams in one category. */
@Serializable data class CategoryRoute(val id: String, val name: String)

data class CategoryState(
    val streams: List<Stream>? = null,
    val cursor: String? = null,
    val loading: Boolean = false,
    /** [loading] the first page (again), not a further one. */
    val refreshing: Boolean = false,
    val error: String? = null,
)

@HiltViewModel
class CategoryViewModel @Inject constructor(
    savedState: SavedStateHandle,
    private val helix: HelixClient,
    @ApplicationContext private val context: Context,
    mutedChannels: app.ultraviolet.channels.MutedChannels,
) : ViewModel(screenScope()) {
    val route = savedState.toRoute<CategoryRoute>()
    private val _state = MutableStateFlow(CategoryState())
    /** Without muted channels (MutedChannels). */
    val state: StateFlow<CategoryState> = kotlinx.coroutines.flow.combine(_state, mutedChannels.ids) { s, muted ->
        s.copy(streams = s.streams?.let { app.ultraviolet.channels.MutedChannels.visible(it, muted) })
    }.stateIn(viewModelScope, kotlinx.coroutines.flow.SharingStarted.Eagerly, CategoryState())

    private var job: Job? = null

    init {
        load(reset = true)
    }

    /** First page ([reset]) or the next one (a page of 30 per tap: no endless background loading). */
    fun load(reset: Boolean) {
        if (_state.value.loading && !reset) return
        val after = if (reset) null else _state.value.cursor ?: return
        job?.cancel()
        _state.update { it.copy(loading = true, refreshing = reset, error = null) }
        job = viewModelScope.launch {
            try {
                val page = helix.getStreamsByGames(listOf(route.id), first = 30, after = after)
                _state.update {
                    val list = if (reset) page.data else it.streams.orEmpty() + page.data
                    it.copy(streams = list.distinctBy { s -> s.id }, cursor = page.nextCursor)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update { it.copy(error = NetworkDiagnostics.explain(context, e)) }
            } finally {
                // Cancelled: the next load has started, and these are its to clear.
                if (isActive) _state.update { it.copy(loading = false, refreshing = false) }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CategoryScreen(
    onBack: () -> Unit,
    openChannel: (String) -> Unit,
    vm: CategoryViewModel = hiltViewModel(),
    follow: FollowActionsViewModel = hiltViewModel(),
) {
    val state by vm.state.collectAsStateWithLifecycle()
    val saved by follow.savedIds.collectAsStateWithLifecycle()
    val changes by follow.changes.collectAsStateWithLifecycle()
    val unfollow = rememberUnfollowConfirmation()
    val actions = LocalAppActions.current
    Scaffold(
        topBar = {
            // Follow the category (a row on Following) and alerts when followed channels play it.
            BackTopBar(vm.route.name, onBack = onBack) { FollowCategoryActions(vm.route.id, vm.route.name) }
        },
    ) { padding ->
        val pinch = rememberStreamGrid()
        PullToRefreshBox(
            isRefreshing = state.refreshing,
            onRefresh = { Thumbnails.refresh(); vm.load(reset = true) },
            modifier = Modifier.padding(padding).fillMaxSize(),
        ) {
            StreamGrid(pinch, PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 16.dp)) {
                state.error?.let { wideItem { ErrorNote(it, onRetry = { vm.load(reset = state.cursor == null) }) } }
                if (state.streams?.isEmpty() == true && state.cursor == null && !state.loading) {
                    wideItem { EmptyState(Icons.Default.Bedtime, null, stringResource(R.string.category_nobody_live)) }
                }
                if (state.streams == null && state.error == null) streamPlaceholders()
                items(state.streams.orEmpty(), key = { it.id }) { s ->
                    StreamCard(
                        modifier = Modifier.animateItem(),
                        stream = s,
                        followed = changes[s.userId],
                        saved = s.userId in saved,
                        follow = follow,
                        onClick = { openChannel(s.userLogin) },
                        // Live streams with the tag across Twitch (the start screen's Browse page).
                        onTag = actions.openTagSearch,
                        onUnfollowRequest = { unfollow.channel = it },
                    )
                }
                if (!state.refreshing && (state.cursor != null || (state.loading && state.streams != null))) {
                    wideItem {
                        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                            if (state.loading) CircularProgressIndicator() else OutlinedButton(onClick = { vm.load(reset = false) }) { Text(stringResource(R.string.load_more)) }
                        }
                    }
                }
            }
        }
    }
    FollowDialogs(follow, unfollow.channel, onConfirmDismiss = { unfollow.channel = null })
}
