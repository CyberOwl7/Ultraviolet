package app.ultraviolet.ui.settings

import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.res.stringResource
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.ultraviolet.R
import app.ultraviolet.background.screenScope
import app.ultraviolet.chat.MentionAlerts
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class MentionAlertsViewModel @Inject constructor(
    private val alerts: MentionAlerts,
    session: app.ultraviolet.session.SessionStore,
) : ViewModel(screenScope()) {
    val loggedIn = session.account != null
    val enabled = alerts.enabled.stateIn(viewModelScope, SharingStarted.Eagerly, false)
    fun set(on: Boolean) = viewModelScope.launch { alerts.setEnabled(on) }
}

/** Settings › Chat: mention alerts while the app is out of sight (chat/MentionAlerts.kt). Accounts only. */
internal fun LazyListScope.mentionAlertSettings() {
    item(key = "mention-alerts") { MentionAlertsRow() }
}

@Composable
private fun MentionAlertsRow(vm: MentionAlertsViewModel = hiltViewModel()) {
    if (!vm.loggedIn) return
    val on by vm.enabled.collectAsStateWithLifecycle()
    SwitchRow(stringResource(R.string.mention_alerts_setting), stringResource(R.string.mention_alerts_setting_summary), on, rememberNotificationSwitch(vm::set))
}
