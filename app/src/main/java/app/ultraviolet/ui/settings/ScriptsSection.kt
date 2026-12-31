package app.ultraviolet.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.ultraviolet.R
import app.ultraviolet.background.screenScope
import app.ultraviolet.web.UserScripts
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class ScriptsSettingsViewModel @Inject constructor(private val scripts: UserScripts) : ViewModel(screenScope()) {
    val rules = scripts.rules.stateIn(viewModelScope, SharingStarted.Eagerly, null)
    val sources = scripts.sources.stateIn(viewModelScope, SharingStarted.Eagerly, null)
    val status = scripts.status

    fun save(rules: String, sources: String) = viewModelScope.launch { scripts.save(rules, sources) }

    fun update() = viewModelScope.launch { scripts.update() }
}

/** Settings › Scripts: the user's scriptlet rules and the resource lists they come from (UserScripts). */
internal fun LazyListScope.scriptsSettings() {
    item(key = "scripts") { ScriptsEditor() }
}

@Composable
private fun ScriptsEditor(vm: ScriptsSettingsViewModel = hiltViewModel()) {
    val savedRules by vm.rules.collectAsStateWithLifecycle()
    val savedSources by vm.sources.collectAsStateWithLifecycle()
    val status by vm.status.collectAsStateWithLifecycle()
    var rules by rememberSaveable { mutableStateOf<String?>(null) }
    var sources by rememberSaveable { mutableStateOf<String?>(null) }
    // The fields start from what is stored, once it is read.
    LaunchedEffect(savedRules) { if (rules == null) rules = savedRules }
    LaunchedEffect(savedSources) { if (sources == null) sources = savedSources }
    val mono = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace)
    Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(R.string.scripts_explain), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(stringResource(R.string.scripts_warning), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
        OutlinedTextField(
            value = rules.orEmpty(),
            onValueChange = { rules = it },
            label = { Text(stringResource(R.string.scripts_rules)) },
            placeholder = { Text("twitch.tv##+js(no-fetch-if, edge.ads.twitch.tv)", style = mono) },
            textStyle = mono,
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false, keyboardType = KeyboardType.Uri),
            modifier = Modifier.fillMaxWidth().heightIn(min = 140.dp),
        )
        OutlinedTextField(
            value = sources.orEmpty(),
            onValueChange = { sources = it },
            label = { Text(stringResource(R.string.scripts_sources)) },
            supportingText = { Text(stringResource(R.string.scripts_sources_hint)) },
            textStyle = mono,
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false, keyboardType = KeyboardType.Uri),
            modifier = Modifier.fillMaxWidth().heightIn(min = 96.dp),
        )
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { vm.save(rules.orEmpty(), sources.orEmpty()) }) { Text(stringResource(R.string.save)) }
            OutlinedButton(onClick = vm::update) { Text(stringResource(R.string.scripts_update)) }
        }
        when (val s = status) {
            UserScripts.Status.Loading -> LinearProgressIndicator(Modifier.fillMaxWidth())
            is UserScripts.Status.Ready -> Text(
                listOfNotNull(
                    pluralStringResource(R.plurals.scripts_active, s.rules, s.rules),
                    pluralStringResource(R.plurals.scripts_resources, s.resources, s.resources),
                    s.unknown.takeIf { it.isNotEmpty() }?.let { stringResource(R.string.scripts_unknown, it.joinToString()) },
                    s.failed.takeIf { it.isNotEmpty() }?.let { pluralStringResource(R.plurals.scripts_failed, it.size, it.size) },
                ).joinToString(" · "),
                style = MaterialTheme.typography.bodySmall,
                color = if (s.unknown.isEmpty() && s.failed.isEmpty()) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error,
            )
            UserScripts.Status.Idle -> Unit
        }
    }
}
