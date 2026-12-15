package app.ultraviolet.ui.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BatteryAlert
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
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
import app.ultraviolet.streaks.CreatorSupport
import app.ultraviolet.streaks.CreatorSupportPrefs
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class CreatorSupportViewModel @Inject constructor(
    private val support: CreatorSupport,
    private val autoLurk: AutoLurk,
) : ViewModel() {
    val prefs = support.prefs.stateIn(viewModelScope, SharingStarted.Eagerly, CreatorSupportPrefs())
    val login = support.login.stateIn(viewModelScope, SharingStarted.Eagerly, CreatorSupport.CREATOR_LOGIN)

    private val _prompt = MutableStateFlow(false)
    /** The one-time question is due (see CreatorSupport.checkPrompt). */
    val prompt = _prompt.asStateFlow()

    fun exempt() = autoLurk.exempt()
    fun setEnabled(on: Boolean) = viewModelScope.launch { support.setEnabled(on) }
    fun setPriority(on: Boolean) = viewModelScope.launch { support.setPriority(on) }

    /** App start: whether to ask, and keep the background check running while it is on. */
    fun checkPrompt() = viewModelScope.launch {
        support.ensureScheduled()
        _prompt.value = support.checkPrompt()
    }

    /** The one-time question answered ([yes], with [priority]) or dismissed: never asked again. */
    fun answer(yes: Boolean, priority: Boolean) = viewModelScope.launch {
        _prompt.value = false
        support.setPrompted()
        if (yes) {
            support.setPriority(priority)
            support.setEnabled(true)
        }
    }
}

/** Settings › Creator support: lurk the app creator's channel (CreatorSupport), optionally with priority. */
internal fun LazyListScope.creatorSupportSettings() {
    item { CreatorSupportSection() }
}

@Composable
private fun CreatorSupportSection(vm: CreatorSupportViewModel = hiltViewModel()) {
    val prefs by vm.prefs.collectAsStateWithLifecycle()
    val login by vm.login.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var exempt by remember { mutableStateOf(vm.exempt()) }
    // Back from Android's dialog or settings.
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { exempt = vm.exempt() }
    Column {
        Text(
            stringResource(R.string.creator_support_intro, login),
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
        )
        SwitchRow(stringResource(R.string.creator_support_switch), stringResource(R.string.creator_support_switch_summary), prefs.enabled) { on ->
            vm.setEnabled(on)
            if (on && !vm.exempt()) requestAutoLurkExemption(context)
        }
        if (prefs.enabled) {
            SwitchRow(stringResource(R.string.creator_support_priority), stringResource(R.string.creator_support_priority_summary), prefs.priority) {
                vm.setPriority(it)
            }
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    if (exempt) Icons.Default.CheckCircle else Icons.Default.BatteryAlert, null,
                    Modifier.size(18.dp),
                    tint = if (exempt) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                )
                Text(
                    stringResource(if (exempt) R.string.autolurk_exempt_ok else R.string.creator_support_exempt_missing),
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(start = 8.dp).weight(1f),
                )
                if (!exempt) TextButton(onClick = { requestAutoLurkExemption(context) }) { Text(stringResource(R.string.autolurk_exempt_fix)) }
            }
        }
    }
}

/**
 * The one-time question, about a week after the app was first opened (CreatorSupport.shouldPrompt): support the
 * creator by lurking their channel, optionally with priority. Any answer, or dismissing it, ends the asking.
 * Returns whether it is showing (the update dialog waits for it rather than opening on top).
 */
@Composable
fun CreatorSupportPrompt(vm: CreatorSupportViewModel = hiltViewModel()): Boolean {
    LaunchedEffect(Unit) { vm.checkPrompt() }
    val show by vm.prompt.collectAsStateWithLifecycle()
    if (!show) return false
    val login by vm.login.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var priority by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = { vm.answer(yes = false, priority = false) },
        title = { Text(stringResource(R.string.creator_support_prompt_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(stringResource(R.string.creator_support_prompt_text, login))
                Row(
                    Modifier.fillMaxWidth().padding(top = 8.dp).clickable { priority = !priority },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Checkbox(checked = priority, onCheckedChange = { priority = it })
                    Text(stringResource(R.string.creator_support_prompt_priority), style = MaterialTheme.typography.bodyMedium)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                vm.answer(yes = true, priority = priority)
                if (!vm.exempt()) requestAutoLurkExemption(context)
            }) { Text(stringResource(R.string.creator_support_prompt_yes)) }
        },
        dismissButton = { TextButton(onClick = { vm.answer(yes = false, priority = false) }) { Text(stringResource(R.string.creator_support_prompt_no)) } },
    )
    return true
}
