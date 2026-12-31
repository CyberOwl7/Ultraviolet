package app.ultraviolet.ui.chat

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.ultraviolet.R
import app.ultraviolet.background.screenScope
import app.ultraviolet.chat.ChatHistory
import app.ultraviolet.chat.ChatLog
import app.ultraviolet.chat.ChatQuery
import app.ultraviolet.settings.AppDateTime
import app.ultraviolet.twitch.chat.ChatMessage
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject

/** What the chat search sheet shows: null results while nothing was searched yet. */
data class ChatSearchState(val results: List<ChatMessage>? = null, val keepsLog: Boolean = true, val searched: Int = 0)

@HiltViewModel
class ChatSearchViewModel @Inject constructor(private val log: ChatLog, private val history: ChatHistory) : ViewModel(screenScope()) {
    private val _state = MutableStateFlow(ChatSearchState())
    val state: StateFlow<ChatSearchState> = _state.asStateFlow()
    private var channelId: String? = null
    private var messages: List<ChatMessage>? = null
    private var job: Job? = null

    fun bind(channel: String) {
        if (channelId == channel) return
        channelId = channel
        messages = null
        viewModelScope.launch { _state.value = _state.value.copy(keepsLog = history.keepsLocal()) }
    }

    fun search(text: String) {
        val channel = channelId ?: return
        job?.cancel()
        job = viewModelScope.launch {
            delay(TYPING_PAUSE_MS)
            val all = messages ?: log.recent(channel, MAX_SEARCHED).map { it.first }.also { messages = it }
            val found = withContext(Dispatchers.Default) { ChatQuery.search(all, ChatQuery.parse(text)) }
            _state.value = _state.value.copy(results = if (text.isBlank()) null else found, searched = all.size)
        }
    }

    private companion object {
        const val TYPING_PAUSE_MS = 250L
        /** All of a channel's messages in the log: read once, searched again at every pause in typing. */
        const val MAX_SEARCHED = ChatLog.PER_CHANNEL
    }
}

/** The channel menu's "Search chat": the messages of [channelId] kept on the phone, searched as you type. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatSearchSheet(channelId: String, onDismiss: () -> Unit, vm: ChatSearchViewModel = hiltViewModel(key = "chat-search:$channelId")) {
    LaunchedEffect(channelId) { vm.bind(channelId) }
    val state by vm.state.collectAsStateWithLifecycle()
    var query by rememberSaveable { mutableStateOf("") }
    val context = LocalContext.current
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.fillMaxWidth().heightIn(min = 300.dp, max = 640.dp)) {
            OutlinedTextField(
                query, { query = it; vm.search(it) },
                placeholder = { Text(stringResource(R.string.chat_search_hint)) },
                leadingIcon = { Icon(Icons.Default.Search, null) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
            )
            val results = state.results
            when {
                !state.keepsLog -> Note(stringResource(R.string.chat_search_no_log))
                results == null -> Note(stringResource(R.string.chat_search_help))
                results.isEmpty() -> Note(pluralStringResource(R.plurals.chat_search_none, state.searched, state.searched))
                else -> LazyColumn {
                    items(results, key = { it.id }) { m ->
                        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)) {
                            Text(
                                (m.timestampMillis?.let { AppDateTime.full(context, it) + " · " }.orEmpty()) + m.displayName,
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.primary,
                            )
                            Text(m.text, style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Note(text: String) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(16.dp))
}
