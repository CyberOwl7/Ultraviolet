package app.ultraviolet.ui.settings

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.provider.Settings
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BatteryAlert
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.NotificationsOff
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.ultraviolet.R
import app.ultraviolet.notify.canPostNotifications
import app.ultraviolet.streaks.AutoLurk
import app.ultraviolet.streaks.AutoLurkPrefs
import app.ultraviolet.streaks.BackgroundLurk
import app.ultraviolet.streaks.StreakWorker
import app.ultraviolet.ui.common.ChipChoices
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class AutoLurkViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val autoLurk: AutoLurk,
    private val lurk: BackgroundLurk,
) : ViewModel() {
    val prefs = autoLurk.prefs.stateIn(viewModelScope, SharingStarted.Eagerly, AutoLurkPrefs())
    fun exempt() = autoLurk.exempt()
    /** Off also ends the lurks playing now, as the home screen menu's Stop does. */
    fun setEnabled(on: Boolean) = viewModelScope.launch {
        autoLurk.setEnabled(on)
        if (!on) lurk.stopAll(remember = false)
    }
    fun setMinutes(m: Int) = viewModelScope.launch { autoLurk.setMinutes(m) }

    // For LurkSetup.
    fun ifEnabled(block: () -> Unit) { viewModelScope.launch { if (autoLurk.current().enabled) block() } }
    fun askExemptionOnce(answer: (Boolean) -> Unit) { viewModelScope.launch { answer(autoLurk.takeExemptionAsk()) } }
    fun checkNow() = StreakWorker.runSoon(context)
}

/**
 * Settings › Watch streak: the background lurk, on until turned off. Turning it back on asks for what Android wants
 * first ([LurkSetup]). Without the exemption from battery optimisation nothing starts while the app is closed (streak
 * channels get the reminder instead), without notifications nothing starts at all; a row says so.
 */
@Composable
fun AutoLurkSettings(vm: AutoLurkViewModel = hiltViewModel()) {
    val prefs by vm.prefs.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var exempt by remember { mutableStateOf(vm.exempt()) }
    var canNotify by remember { mutableStateOf(canPostNotifications(context)) }
    val setup = rememberLurkSetup(vm)
    // Back from Android's dialog or settings.
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        exempt = vm.exempt()
        canNotify = canPostNotifications(context)
    }

    SwitchRow(stringResource(R.string.autolurk_title), stringResource(R.string.autolurk_summary), prefs.enabled) { on ->
        if (on) setup.start { vm.setEnabled(true) } else vm.setEnabled(false)
    }
    if (prefs.enabled) {
        if (!canNotify) {
            StatusRow(Icons.Default.NotificationsOff, stringResource(R.string.autolurk_notifications_missing), ok = false) { openNotificationSettings(context) }
        }
        BatteryStatusRow(exempt, R.string.autolurk_exempt_missing)
        Label(stringResource(R.string.autolurk_duration))
        ChipChoices(AutoLurk.MINUTES, prefs.minutes, vm::setMinutes) { m -> pluralStringResource(R.plurals.autolurk_minutes, m, m) }
    }
}

/** Whether Android lets the app work in the background ([exempt]), or [missing] with a button to allow it. */
@Composable
internal fun BatteryStatusRow(exempt: Boolean, @StringRes missing: Int) {
    val context = LocalContext.current
    StatusRow(
        if (exempt) Icons.Default.CheckCircle else Icons.Default.BatteryAlert,
        stringResource(if (exempt) R.string.autolurk_exempt_ok else missing),
        ok = exempt,
    ) { requestAutoLurkExemption(context) }
}

/** What a setting needs from Android: there ([ok]), or missing, with a button to fix it. */
@Composable
private fun StatusRow(icon: ImageVector, text: String, ok: Boolean, onFix: () -> Unit) {
    val color = if (ok) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error
    Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, Modifier.size(18.dp), tint = color)
        Text(text, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(horizontal = 8.dp).weight(1f))
        if (!ok) TextButton(onClick = onFix) { Text(stringResource(R.string.autolurk_exempt_fix)) }
    }
}

/** Android's "let this app run in the background?" dialog, or its list of apps where the dialog doesn't exist. */
internal fun requestAutoLurkExemption(context: Context) {
    try {
        context.startActivity(AutoLurk.exemptionRequest(context))
    } catch (_: ActivityNotFoundException) {
        runCatching { context.startActivity(AutoLurk.exemptionSettings()) }
    } catch (_: SecurityException) {
        runCatching { context.startActivity(AutoLurk.exemptionSettings()) }
    }
}

/** Android's notification settings of the app (they also work after the permission was refused for good). */
private fun openNotificationSettings(context: Context) {
    runCatching {
        context.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName))
    }
}
