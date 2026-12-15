package app.ultraviolet.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.ultraviolet.R
import app.ultraviolet.chat.ChatFilterSettings
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class ChatFiltersViewModel @Inject constructor(private val store: ChatFilterSettings) : ViewModel() {
    val texts = store.texts.stateIn(viewModelScope, SharingStarted.Eagerly, null)
    // Not cancelled with the screen: the last text typed is still saved when Settings closes right after.
    fun save(t: ChatFilterSettings.Texts) = viewModelScope.launch(kotlinx.coroutines.NonCancellable) { store.save(t) }
}

/** Settings › Chat › Highlights and filters (chat/ChatFilters.kt). */
internal fun LazyListScope.chatFilterSettings() {
    item { ChatFiltersSection() }
}

@Composable
private fun ChatFiltersSection(vm: ChatFiltersViewModel = hiltViewModel()) {
    val stored by vm.texts.collectAsStateWithLifecycle()
    val start = stored ?: return
    // Typed text is saved a moment after the last key, not on every one.
    var texts by rememberSaveable(stateSaver = TextsSaver) { mutableStateOf(start) }
    // Left within the pause (back, or scrolled away): saved then.
    val latest by androidx.compose.runtime.rememberUpdatedState(texts)
    androidx.compose.runtime.DisposableEffect(Unit) {
        onDispose { if (latest != vm.texts.value) vm.save(latest) }
    }
    LaunchedEffect(texts) {
        if (texts == stored) return@LaunchedEffect
        delay(SAVE_DELAY_MS)
        vm.save(texts)
    }
    Column {
        Heading(stringResource(R.string.settings_chat_filters))
        Label(stringResource(R.string.settings_chat_filters_title), stringResource(R.string.settings_chat_filters_summary))
        FilterBox(stringResource(R.string.settings_highlight_words), texts.highlightWords) { texts = texts.copy(highlightWords = it) }
        FilterBox(stringResource(R.string.settings_highlight_users), texts.highlightUsers) { texts = texts.copy(highlightUsers = it) }
        FilterBox(stringResource(R.string.settings_hide_words), texts.hideWords) { texts = texts.copy(hideWords = it) }
        FilterBox(stringResource(R.string.settings_hide_users), texts.hideUsers) { texts = texts.copy(hideUsers = it) }
    }
}

@Composable
private fun FilterBox(label: String, value: String, onChange: (String) -> Unit) {
    OutlinedTextField(
        value, { onChange(it.take(MAX_CHARS)) },
        label = { Text(label) },
        minLines = 2,
        maxLines = 6,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
    )
}

private val TextsSaver = androidx.compose.runtime.saveable.listSaver<ChatFilterSettings.Texts, String>(
    save = { listOf(it.highlightWords, it.highlightUsers, it.hideWords, it.hideUsers) },
    restore = { ChatFilterSettings.Texts(it[0], it[1], it[2], it[3]) },
)

private const val SAVE_DELAY_MS = 600L
private const val MAX_CHARS = 4_000
