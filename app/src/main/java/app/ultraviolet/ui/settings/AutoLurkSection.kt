package app.ultraviolet.ui.settings

import android.content.ActivityNotFoundException
import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BatteryAlert
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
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
import app.ultraviolet.streaks.AutoLurk
import app.ultraviolet.streaks.AutoLurkPrefs
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class AutoLurkViewModel @Inject constructor(private val autoLurk: AutoLurk) : ViewModel() {
    val prefs = autoLurk.prefs.stateIn(viewModelScope, SharingStarted.Eagerly, AutoLurkPrefs())
    fun exempt() = autoLurk.exempt()
    fun setEnabled(on: Boolean) = viewModelScope.launch { autoLurk.setEnabled(on) }
    fun setMinutes(m: Int) = viewModelScope.launch { autoLurk.setMinutes(m) }
}

/**
 * Settings › Watch streak: the opt-in background lurk. Turning it on explains the cost and the Android rule
 * first, then asks Android to exclude the app from battery optimisation. Without that exemption the switch stays on
 * but nothing starts by itself (the reminder with its Lurk button is what you get), and the row says so.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AutoLurkSettings(vm: AutoLurkViewModel = hiltViewModel()) {
    val prefs by vm.prefs.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var exempt by remember { mutableStateOf(vm.exempt()) }
    var explain by remember { mutableStateOf(false) }
    // Back from Android's dialog or settings.
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { exempt = vm.exempt() }

    SwitchRow(stringResource(R.string.autolurk_title), stringResource(R.string.autolurk_summary), prefs.enabled) { on ->
        if (on) explain = true else vm.setEnabled(false)
    }
    if (prefs.enabled) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    if (exempt) Icons.Default.CheckCircle else Icons.Default.BatteryAlert, null,
                    Modifier.size(18.dp),
                    tint = if (exempt) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                )
                Text(
                    stringResource(if (exempt) R.string.autolurk_exempt_ok else R.string.autolurk_exempt_missing),
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(start = 8.dp).weight(1f),
                )
                if (!exempt) TextButton(onClick = { requestAutoLurkExemption(context) }) { Text(stringResource(R.string.autolurk_exempt_fix)) }
            }
            Text(stringResource(R.string.autolurk_duration), style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = 4.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                AutoLurk.MINUTES.forEach { m ->
                    FilterChip(
                        selected = prefs.minutes == m,
                        onClick = { vm.setMinutes(m) },
                        label = { Text(pluralStringResource(R.plurals.autolurk_minutes, m, m)) },
                    )
                }
            }
        }
    }
    if (explain) {
        AlertDialog(
            onDismissRequest = { explain = false },
            title = { Text(stringResource(R.string.autolurk_explain_title)) },
            text = { Text(stringResource(R.string.autolurk_explain_text), Modifier.verticalScroll(rememberScrollState())) },
            confirmButton = {
                TextButton(onClick = {
                    explain = false
                    vm.setEnabled(true)
                    if (!vm.exempt()) requestAutoLurkExemption(context)
                }) { Text(stringResource(R.string.autolurk_explain_continue)) }
            },
            dismissButton = { TextButton(onClick = { explain = false }) { Text(stringResource(R.string.cancel)) } },
        )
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
