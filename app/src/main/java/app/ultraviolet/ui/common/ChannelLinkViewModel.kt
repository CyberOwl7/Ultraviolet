package app.ultraviolet.ui.common

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.ultraviolet.background.screenScope
import app.ultraviolet.channels.ChannelDirectory
import app.ultraviolet.twitch.catching
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * A channel link tapped in chat: whether that channel is live, so it opens like a search result (the stream when
 * live, the channel page when not). When that can't be found out it goes to the stream screen, as links did before.
 */
@HiltViewModel
class ChannelLinkViewModel @Inject constructor(private val directory: ChannelDirectory) : ViewModel(screenScope()) {
    private var asking: Job? = null

    fun open(login: String, go: (login: String, live: Boolean) -> Unit) {
        asking?.cancel()
        asking = viewModelScope.launch {
            val live = catching { directory.user(login)?.let { directory.stream(it) != null } }.getOrNull()
            go(login, live ?: true)
        }
    }
}
