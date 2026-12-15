package app.ultraviolet.ui.common

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.ultraviolet.channels.ChannelDirectory
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * A channel link tapped in chat: whether that channel is live, so it opens like a search result (the stream when
 * live, the channel page when not). When that can't be found out it goes to the stream screen, as links did before.
 */
@HiltViewModel
class ChannelLinkViewModel @Inject constructor(private val directory: ChannelDirectory) : ViewModel() {
    private var asking: Job? = null

    fun open(login: String, go: (login: String, live: Boolean) -> Unit) {
        asking?.cancel()
        asking = viewModelScope.launch {
            val live = try {
                directory.user(login)?.let { directory.stream(it) != null }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                null
            }
            go(login, live ?: true)
        }
    }
}
