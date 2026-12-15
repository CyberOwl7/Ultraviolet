package app.ultraviolet.ui.settings

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.core.content.ContextCompat
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.ultraviolet.R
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
) : ViewModel() {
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
    val context = LocalContext.current
    // Android 13+: notifications need the permission; turned on only once it's granted.
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted -> if (granted) vm.set(true) }
    SwitchRow(stringResource(R.string.mention_alerts_setting), stringResource(R.string.mention_alerts_setting_summary), on) { want ->
        val needsPermission = want && Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        if (needsPermission) ask.launch(Manifest.permission.POST_NOTIFICATIONS) else vm.set(want)
    }
}
