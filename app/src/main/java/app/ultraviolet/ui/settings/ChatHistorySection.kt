package app.ultraviolet.ui.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.TextButton
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.input.KeyboardType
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
import app.ultraviolet.twitch.chat.ChatLogArchive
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
    fun setOnOpen(count: Int) = viewModelScope.launch { settings.setOnOpen(count) }
    fun setKeepDays(days: Int) = viewModelScope.launch { settings.setKeepDays(days) }
    fun setLoadArchive(on: Boolean) = viewModelScope.launch { settings.setLoadArchive(on) }
    fun setArchiveUrl(url: String) = viewModelScope.launch { settings.setArchiveUrl(url) }
    fun clear() = viewModelScope.launch {
        log.clear()
        refreshCount()
    }
}

/** The chat log service's address: blank goes back to the default. */
@Composable
private fun ArchiveUrlDialog(current: String, onSave: (String) -> Unit, onDismiss: () -> Unit) {
    var text by remember { mutableStateOf(if (current == ChatLogArchive.DEFAULT_URL) "" else current) }
    val valid = text.isBlank() || ChatLogArchive.isValidUrl(text.trim())
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.chat_history_archive_url)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.chat_history_archive_url_help, ChatLogArchive.DEFAULT_URL), style = MaterialTheme.typography.bodyMedium)
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    singleLine = true,
                    placeholder = { Text(ChatLogArchive.DEFAULT_URL) },
                    isError = !valid,
                    supportingText = if (valid) null else { { Text(stringResource(R.string.chat_history_archive_url_invalid)) } },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = { TextButton(onClick = { onSave(text.trim()) }, enabled = valid) { Text(stringResource(R.string.chat_history_archive_url_save)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(android.R.string.cancel)) } },
    )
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
        PickRow(
            stringResource(R.string.chat_history_on_open),
            stringResource(R.string.chat_history_on_open_summary),
            prefs.onOpen,
            ChatHistoryPrefs.ON_OPEN_OPTIONS.map { it to pluralStringResource(R.plurals.chat_history_messages, it, it) },
            vm::setOnOpen,
        )
        if (prefs.keepLocal) {
            PickRow(
                stringResource(R.string.chat_history_keep_days),
                null,
                prefs.keepDays,
                ChatHistoryPrefs.KEEP_DAYS_OPTIONS.map { it to pluralStringResource(R.plurals.chat_history_days, it, it) },
                vm::setKeepDays,
            )
        }
        SwitchRow(
            stringResource(R.string.chat_history_archive),
            stringResource(R.string.chat_history_archive_summary, prefs.archiveUrl.removePrefix("https://")),
            prefs.loadArchive,
            vm::setLoadArchive,
        )
        if (prefs.loadArchive) {
            var editing by remember { mutableStateOf(false) }
            Column(Modifier.fillMaxWidth().clickable { editing = true }.padding(horizontal = 16.dp, vertical = 12.dp)) {
                Text(stringResource(R.string.chat_history_archive_url), style = MaterialTheme.typography.titleMedium)
                Text(prefs.archiveUrl, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (editing) {
                ArchiveUrlDialog(
                    current = prefs.archiveUrl,
                    onSave = { editing = false; vm.setArchiveUrl(it) },
                    onDismiss = { editing = false },
                )
            }
        }
        val count = stored
        if (count != null && count > 0) {
            OutlinedButton(onClick = vm::clear, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) {
                Text(pluralStringResource(R.plurals.chat_history_clear, count, count))
            }
        }
    }
}
