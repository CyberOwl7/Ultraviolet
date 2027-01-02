package app.ultraviolet.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.ultraviolet.R
import app.ultraviolet.background.launchToEnd
import app.ultraviolet.background.screenScope
import app.ultraviolet.chat.ChatFilterRules
import app.ultraviolet.chat.ChatFilterSettings
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class ChatFiltersViewModel @Inject constructor(private val store: ChatFilterSettings) : ViewModel(screenScope()) {
    val texts = store.texts.stateIn(viewModelScope, SharingStarted.Eagerly, null)
    // Not cancelled with the screen: the last text typed is still saved when Settings closes right after.
    fun save(t: ChatFilterSettings.Texts) = launchToEnd { store.save(t) }
}

/** Settings › Chat › Highlights and filters (chat/ChatFilters.kt). */
internal fun LazyListScope.chatFilterSettings() {
    item { ChatFiltersSection() }
}

@Composable
private fun ChatFiltersSection(vm: ChatFiltersViewModel = hiltViewModel()) {
    val stored by vm.texts.collectAsStateWithLifecycle()
    val start = stored ?: return
    var texts by rememberSaveable(stateSaver = TextsSaver) { mutableStateOf(start) }
    SaveTyped(texts, start, vm::save)
    Column {
        Heading(stringResource(R.string.settings_chat_filters))
        Label(stringResource(R.string.settings_chat_filters_title), stringResource(R.string.settings_chat_filters_summary))
        LinesBox(stringResource(R.string.settings_highlight_words), texts.highlightWords, MAX_CHARS) { texts = texts.copy(highlightWords = it) }
        Ignored(texts.highlightWords)
        LinesBox(stringResource(R.string.settings_highlight_users), texts.highlightUsers, MAX_CHARS) { texts = texts.copy(highlightUsers = it) }
        LinesBox(stringResource(R.string.settings_hide_words), texts.hideWords, MAX_CHARS) { texts = texts.copy(hideWords = it) }
        Ignored(texts.hideWords)
        LinesBox(stringResource(R.string.settings_hide_users), texts.hideUsers, MAX_CHARS) { texts = texts.copy(hideUsers = it) }
    }
}

@Composable
private fun Ignored(words: String) {
    val lines = remember(words) { ChatFilterRules.ignored(words) }
    if (lines.isNotEmpty()) Hint(stringResource(R.string.settings_filters_ignored, lines.joinToString("  ")), error = true)
}

private val TextsSaver = androidx.compose.runtime.saveable.listSaver<ChatFilterSettings.Texts, String>(
    save = { listOf(it.highlightWords, it.highlightUsers, it.hideWords, it.hideUsers) },
    restore = { ChatFilterSettings.Texts(it[0], it[1], it[2], it[3]) },
)

private const val MAX_CHARS = 4_000
