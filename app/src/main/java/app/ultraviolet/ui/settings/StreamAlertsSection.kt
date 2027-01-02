package app.ultraviolet.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.listSaver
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
import app.ultraviolet.notify.StreamAlerts
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class StreamAlertsViewModel @Inject constructor(private val store: StreamAlerts) : ViewModel(screenScope()) {
    val rules = store.rules.stateIn(viewModelScope, SharingStarted.Eagerly, null)
    // Not cancelled with the screen: the last text typed is still saved when Settings closes right after.
    fun save(r: StreamAlerts.Rules) = launchToEnd { store.save(r) }
}

/** Settings › Notifications, under the go-live timing: category and title alerts (notify/StreamAlerts.kt). */
internal fun LazyListScope.streamAlertSettings() {
    item(key = "stream-alerts") { StreamAlertsSection() }
}

@Composable
private fun StreamAlertsSection(vm: StreamAlertsViewModel = hiltViewModel()) {
    val stored by vm.rules.collectAsStateWithLifecycle()
    val start = stored ?: return
    var rules by rememberSaveable(stateSaver = RulesSaver) { mutableStateOf(start) }
    // Changed elsewhere (a category's bell) while this page was away: the boxes follow, unless they were edited.
    var shown by rememberSaveable(stateSaver = RulesSaver) { mutableStateOf(start) }
    LaunchedEffect(start) {
        if (rules == shown) rules = start
        shown = start
    }
    SaveTyped(rules, start, vm::save)
    Column {
        Label(stringResource(R.string.alerts_settings), stringResource(R.string.alerts_settings_summary))
        LinesBox(stringResource(R.string.alerts_categories), rules.categories) { rules = rules.copy(categories = it) }
        LinesBox(stringResource(R.string.alerts_words), rules.words) { rules = rules.copy(words = it) }
    }
}

private val RulesSaver = listSaver<StreamAlerts.Rules, String>(
    save = { listOf(it.categories, it.words) },
    restore = { StreamAlerts.Rules(it[0], it[1]) },
)
