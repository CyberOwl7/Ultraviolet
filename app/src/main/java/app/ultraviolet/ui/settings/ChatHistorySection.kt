package app.ultraviolet.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.ultraviolet.R
import app.ultraviolet.chat.ChatHistoryPrefs
import app.ultraviolet.chat.ChatHistorySettings
import app.ultraviolet.chat.ChatLog
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class ChatHistorySettingsViewModel @Inject constructor(
    private val settings: ChatHistorySettings,
    private val log: ChatLog,
) : ViewModel() {
    val prefs = settings.prefs.stateIn(viewModelScope, SharingStarted.Eagerly, ChatHistoryPrefs())
    private val _stored = MutableStateFlow<Int?>(null)
    /** Messages kept on the phone right now. */
    val stored = _stored.asStateFlow()

    fun refreshCount() = viewModelScope.launch { _stored.value = log.count() }
    fun setKeepLocal(on: Boolean) = viewModelScope.launch { settings.setKeepLocal(on) }
    fun setLoadRecent(on: Boolean) = viewModelScope.launch { settings.setLoadRecent(on) }
    fun clear() = viewModelScope.launch {
        log.clear()
        refreshCount()
    }
}

/** Settings › Chat history: the phone's own log and the third-party logger for messages from before joining. */
internal fun LazyListScope.chatHistorySettings() {
    item { ChatHistorySection() }
}

@Composable
private fun ChatHistorySection(vm: ChatHistorySettingsViewModel = hiltViewModel()) {
    val prefs by vm.prefs.collectAsStateWithLifecycle()
    val stored by vm.stored.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { vm.refreshCount() }
    Column {
        Text(
            stringResource(R.string.settings_chat_history),
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
        )
        SwitchRow(stringResource(R.string.chat_history_keep), stringResource(R.string.chat_history_keep_summary), prefs.keepLocal, vm::setKeepLocal)
        SwitchRow(stringResource(R.string.chat_history_recent), stringResource(R.string.chat_history_recent_summary), prefs.loadRecent, vm::setLoadRecent)
        val count = stored
        if (count != null && count > 0) {
            OutlinedButton(onClick = vm::clear, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) {
                Text(pluralStringResource(R.plurals.chat_history_clear, count, count))
            }
        }
    }
}
