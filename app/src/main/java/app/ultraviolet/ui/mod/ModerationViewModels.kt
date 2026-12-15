package app.ultraviolet.ui.mod

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.navigation.toRoute
import app.ultraviolet.R
import app.ultraviolet.mod.ChannelModFeed
import app.ultraviolet.mod.ModActions
import app.ultraviolet.mod.ModFeeds
import app.ultraviolet.mod.ModResult
import app.ultraviolet.mod.ModRoles
import app.ultraviolet.session.SessionStore
import app.ultraviolet.twitch.catching
import app.ultraviolet.twitch.helix.HelixClient
import app.ultraviolet.twitch.helix.Stream
import app.ultraviolet.twitch.helix.UnbanRequest
import app.ultraviolet.twitch.moderation.ModError
import app.ultraviolet.twitch.moderation.ModEvent
import app.ultraviolet.twitch.orElse
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

/** A channel on the moderation screen. */
data class ModChannelItem(val id: String, val login: String, val name: String, val own: Boolean, val stream: Stream?)

data class ModerationListState(
    val channels: List<ModChannelItem> = emptyList(),
    val refreshing: Boolean = false,
    val error: String? = null,
)

/** The channels the user moderates (their own first, then live ones by viewers, then the rest by name). */
@HiltViewModel
class ModerationViewModel @Inject constructor(
    private val roles: ModRoles,
    private val helix: HelixClient,
    private val session: SessionStore,
) : ViewModel() {
    private val streams = MutableStateFlow<Map<String, Stream>>(emptyMap())
    private val status = MutableStateFlow(false to (null as String?))

    val state: StateFlow<ModerationListState> = combine(roles.channels(), streams, status) { rows, live, (refreshing, error) ->
        val me = session.account
        val own = me?.let { ModChannelItem(it.userId, it.login, it.displayName, true, live[it.userId]) }
        val others = rows.filter { it.channelId != me?.userId }.map { ModChannelItem(it.channelId, it.login, it.name, false, live[it.channelId]) }
            .sortedWith(compareBy<ModChannelItem> { it.stream == null }.thenByDescending { it.stream?.viewerCount ?: 0 }.thenBy { it.login })
        ModerationListState(listOfNotNull(own) + others, refreshing, error)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), ModerationListState(refreshing = true))

    init {
        refresh()
    }

    fun refresh() {
        viewModelScope.launch {
            status.value = true to null
            val error = catching {
                roles.refresh()
                val ids = (roles.channelsNow().map { it.channelId } + listOfNotNull(session.account?.userId)).distinct()
                streams.value = ids.chunked(100).flatMap { helix.getStreams(userIds = it) }.associateBy { it.userId }
                null
            }.orElse { e ->
                e.message ?: e.toString()
            }
            status.value = false to error
        }
    }
}

/** Route of one channel's moderation tabs. */
@kotlinx.serialization.Serializable
data class ModChannelRoute(val channelId: String, val login: String, val name: String)

/**
 * One channel's queues on the moderation screen. While this screen is open the channel's moderation events
 * are subscribed (through [ModFeeds], shared with the channel screen), so items arrive live.
 */
@HiltViewModel
class ModQueueViewModel @Inject constructor(
    savedState: SavedStateHandle,
    private val feeds: ModFeeds,
    private val actions: ModActions,
) : ViewModel() {
    val route = savedState.toRoute<ModChannelRoute>()
    val feed: StateFlow<ChannelModFeed> = feeds.state(route.channelId)

    private val snacks = Channel<ModSnack>(Channel.BUFFERED)
    val snackbar: Flow<ModSnack> = snacks.receiveAsFlow()

    init {
        viewModelScope.launch { feeds.follow(route.channelId) }
    }

    fun resolveAutoMod(item: ModEvent.AutoModHeld, allow: Boolean) {
        viewModelScope.launch {
            when (val r = actions.resolveAutoMod(item.messageId, allow)) {
                is ModResult.Ok -> feeds.removeAutoMod(route.channelId, item.messageId)
                is ModResult.Failed -> {
                    if (r.error is ModError.Gone) feeds.removeAutoMod(route.channelId, item.messageId)
                    snacks.send(ModSnack(ModText.Error(r.error, R.string.mod_automod_failed)))
                }
            }
        }
    }

    fun resolveUnbanRequest(request: UnbanRequest, approve: Boolean, note: String?) {
        viewModelScope.launch {
            when (val r = actions.resolveUnbanRequest(route.channelId, request.id, approve, note)) {
                is ModResult.Ok -> {
                    feeds.removeUnbanRequest(route.channelId, request.id)
                    val name = request.userName.ifBlank { request.userLogin }
                    snacks.send(ModSnack(ModText.Res(if (approve) R.string.mod_unban_request_approved else R.string.mod_unban_request_denied, listOf(name))))
                }
                is ModResult.Failed -> {
                    if (r.error is ModError.Gone) feeds.removeUnbanRequest(route.channelId, request.id)
                    snacks.send(ModSnack(ModText.Error(r.error, R.string.mod_unban_request_failed)))
                }
            }
        }
    }

    fun reloadUnbanRequests() = feeds.reloadUnbanRequests(route.channelId)

    fun ban(userId: String, name: String, reason: String?) {
        viewModelScope.launch {
            when (val r = actions.ban(route.channelId, userId, reason)) {
                is ModResult.Ok -> snacks.send(ModSnack(ModText.Res(R.string.mod_banned, listOf(name))) { unban(userId, name) })
                is ModResult.Failed -> snacks.send(ModSnack(ModText.Error(r.error, R.string.mod_ban_failed)))
            }
        }
    }

    private fun unban(userId: String, name: String) {
        viewModelScope.launch {
            when (val r = actions.unban(route.channelId, userId)) {
                is ModResult.Ok -> snacks.send(ModSnack(ModText.Res(R.string.mod_unbanned, listOf(name))))
                is ModResult.Failed -> snacks.send(ModSnack(ModText.Error(r.error, R.string.mod_unban_failed)))
            }
        }
    }
}
