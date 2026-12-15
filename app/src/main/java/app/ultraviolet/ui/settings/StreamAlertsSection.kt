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
import androidx.compose.runtime.saveable.listSaver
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
import app.ultraviolet.notify.StreamAlerts
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class StreamAlertsViewModel @Inject constructor(private val store: StreamAlerts) : ViewModel() {
    val rules = store.rules.stateIn(viewModelScope, SharingStarted.Eagerly, null)
    // Not cancelled with the screen: the last text typed is still saved when Settings closes right after.
    fun save(r: StreamAlerts.Rules) = viewModelScope.launch(kotlinx.coroutines.NonCancellable) { store.save(r) }
}

/** Settings › Notifications, under the go-live timing: category and title alerts (notify/StreamAlerts.kt). */
internal fun LazyListScope.streamAlertSettings(enabled: Boolean) {
    if (!enabled) return
    item(key = "stream-alerts") { StreamAlertsSection() }
}

@Composable
private fun StreamAlertsSection(vm: StreamAlertsViewModel = hiltViewModel()) {
    val stored by vm.rules.collectAsStateWithLifecycle()
    val start = stored ?: return
    // Typed text is saved a moment after the last key, not on every one.
    var rules by rememberSaveable(stateSaver = RulesSaver) { mutableStateOf(start) }
    // Left within the pause (back, or scrolled away): saved then.
    val latest by androidx.compose.runtime.rememberUpdatedState(rules)
    androidx.compose.runtime.DisposableEffect(Unit) {
        onDispose { if (latest != vm.rules.value) vm.save(latest) }
    }
    LaunchedEffect(rules) {
        if (rules == stored) return@LaunchedEffect
        delay(600)
        vm.save(rules)
    }
    Column {
        Label(stringResource(R.string.alerts_settings), stringResource(R.string.alerts_settings_summary))
        RuleBox(stringResource(R.string.alerts_categories), rules.categories) { rules = rules.copy(categories = it) }
        RuleBox(stringResource(R.string.alerts_words), rules.words) { rules = rules.copy(words = it) }
    }
}

@Composable
private fun RuleBox(label: String, value: String, onChange: (String) -> Unit) {
    OutlinedTextField(
        value, { onChange(it.take(2_000)) },
        label = { Text(label) },
        minLines = 2,
        maxLines = 6,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
    )
}

private val RulesSaver = listSaver<StreamAlerts.Rules, String>(
    save = { listOf(it.categories, it.words) },
    restore = { StreamAlerts.Rules(it[0], it[1]) },
)
