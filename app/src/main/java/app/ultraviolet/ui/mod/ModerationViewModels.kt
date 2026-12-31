package app.ultraviolet.ui.mod

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.ultraviolet.background.screenScope
import app.ultraviolet.mod.ModRoles
import app.ultraviolet.session.SessionStore
import app.ultraviolet.twitch.catching
import app.ultraviolet.twitch.helix.HelixClient
import app.ultraviolet.twitch.helix.Stream
import app.ultraviolet.twitch.orElse
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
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
) : ViewModel(screenScope()) {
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

/** Route of one channel's moderation page (ModChannelScreen); [ChannelModViewModel] reads it by these names. */
@kotlinx.serialization.Serializable
data class ModChannelRoute(val channelId: String, val login: String, val name: String)
