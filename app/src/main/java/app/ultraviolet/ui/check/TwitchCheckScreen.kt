package app.ultraviolet.ui.check

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.RemoveCircleOutline
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.ultraviolet.BuildConfig
import app.ultraviolet.R
import app.ultraviolet.check.CheckGroup
import app.ultraviolet.check.CheckItem
import app.ultraviolet.check.CheckResult
import app.ultraviolet.check.CheckResult.State
import app.ultraviolet.check.TwitchCheck
import app.ultraviolet.debug.Redactor
import app.ultraviolet.ui.common.BackTopBar
import app.ultraviolet.ui.nav.LocalAppActions
import app.ultraviolet.ui.settings.Heading
import app.ultraviolet.ui.settings.SettingsCard
import app.ultraviolet.ui.stream.UiText
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.Serializable
import javax.inject.Inject

@Serializable data object TwitchCheckRoute

@HiltViewModel
class TwitchCheckViewModel @Inject constructor(private val check: TwitchCheck) : ViewModel() {
    val results: StateFlow<Map<CheckItem, CheckResult>> = check.results
    fun start() = check.start()
}

/** Settings › Twitch check: one button tries what the app needs from Twitch, the rows say what works. */
@Composable
fun TwitchCheckScreen(onBack: () -> Unit, vm: TwitchCheckViewModel = hiltViewModel()) {
    val results by vm.results.collectAsStateWithLifecycle()
    TwitchCheckPage(results, onStart = vm::start, onBack = onBack)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TwitchCheckPage(results: Map<CheckItem, CheckResult>, onStart: () -> Unit, onBack: () -> Unit) {
    val finished = results.isNotEmpty() && results.values.all { it.state.done }
    Scaffold(topBar = { BackTopBar(stringResource(R.string.check_title), onBack = onBack) }) { padding ->
        LazyColumn(Modifier.padding(padding).fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
            item(key = "top") { Top(results, finished, onStart) }
            if (results.isEmpty()) return@LazyColumn
            val problems = if (finished) CheckItem.entries.filter { results[it]?.state?.problem == true }.sortedBy { results[it]?.state != State.Fails } else emptyList()
            if (problems.isNotEmpty()) {
                item(key = "problems-title") { Heading(stringResource(R.string.check_problems)) }
                item(key = "problems") { SettingsCard { problems.forEach { ItemRow(it, results.getValue(it), explain = true) } } }
            }
            CheckGroup.entries.forEach { group ->
                val items = CheckItem.entries.filter { it.group == group && it !in problems }
                if (items.isEmpty()) return@forEach
                item(key = "title:${group.name}") {
                    Heading(stringResource(group.title))
                    group.note?.let { Note(stringResource(it), Modifier.padding(start = 16.dp, end = 16.dp, bottom = 4.dp)) }
                }
                item(key = group.name) { SettingsCard { items.forEach { ItemRow(it, results[it] ?: CheckResult.Waiting, explain = false) } } }
            }
        }
    }
}

/** What the page is for, how it went, and the buttons. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Top(results: Map<CheckItem, CheckResult>, finished: Boolean, onStart: () -> Unit) {
    val context = LocalContext.current
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (results.isEmpty()) {
            Text(stringResource(R.string.check_explained), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Button(onClick = onStart) { Text(stringResource(R.string.check_start)) }
        } else if (!finished) {
            val done = results.values.count { it.state.done }
            Text(stringResource(R.string.check_running, done, results.size), style = MaterialTheme.typography.titleMedium)
            LinearProgressIndicator(progress = { done.toFloat() / results.size }, modifier = Modifier.fillMaxWidth())
        } else {
            Text(headline(results), style = MaterialTheme.typography.titleLarge, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
            Note(counts(results))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = onStart) { Text(stringResource(R.string.check_again)) }
                OutlinedButton(onClick = { share(context, report(context, results)) }) {
                    Icon(Icons.Default.Share, null, Modifier.padding(end = 6.dp).size(18.dp))
                    Text(stringResource(R.string.check_share))
                }
                OutlinedButton(onClick = {
                    copy(context, report(context, results))
                    Toast.makeText(context, R.string.check_copied, Toast.LENGTH_SHORT).show()
                }) {
                    Icon(Icons.Default.ContentCopy, null, Modifier.padding(end = 6.dp).size(18.dp))
                    Text(stringResource(R.string.check_copy))
                }
            }
            Note(stringResource(R.string.check_share_note))
        }
    }
}

private fun Map<CheckItem, CheckResult>.count(state: State) = values.count { it.state == state }

@Composable
private fun headline(results: Map<CheckItem, CheckResult>): String {
    val fails = results.count(State.Fails)
    val partly = results.count(State.Partly)
    return when {
        fails > 0 -> stringResource(R.string.check_found, fails)
        partly > 0 -> stringResource(R.string.check_found_partly, partly)
        results.count(State.Skipped) > 0 -> stringResource(R.string.check_all_good_skipped)
        else -> stringResource(R.string.check_all_good)
    }
}

@Composable
private fun counts(results: Map<CheckItem, CheckResult>): String =
    stringResource(R.string.check_counts, results.count(State.Works), results.count(State.Partly), results.count(State.Fails), results.count(State.Skipped))

@Composable
private fun Note(text: String, modifier: Modifier = Modifier) =
    Text(text, modifier, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

/** One thing checked; [explain]: with what in the app needs it, for one that has a problem. */
@Composable
private fun ItemRow(item: CheckItem, result: CheckResult, explain: Boolean) {
    val actions = LocalAppActions.current
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp)) {
        Box(Modifier.padding(top = 2.dp).size(20.dp), contentAlignment = Alignment.Center) { StateIcon(result.state) }
        Column(Modifier.weight(1f).padding(start = 14.dp)) {
            Text(stringResource(item.title), style = MaterialTheme.typography.bodyLarge)
            result.detail?.let { Note(it.resolve()) }
            if (explain || !result.state.done) item.use?.let { Note(stringResource(R.string.check_used_for, stringResource(it))) }
            if (result.state.problem) result.words?.let { Note(stringResource(R.string.check_twitch_said, it)) }
            when (result.fix) {
                CheckResult.Fix.LogIn -> TextButton(onClick = actions.openRelogin, contentPadding = PaddingValues(0.dp)) { Text(stringResource(R.string.log_in)) }
                CheckResult.Fix.WebLogin -> TextButton(onClick = actions.openWebLogin, contentPadding = PaddingValues(0.dp)) { Text(stringResource(R.string.web_login_button)) }
                null -> {}
            }
        }
    }
}

@Composable
private fun StateIcon(state: State) {
    val colors = MaterialTheme.colorScheme
    val (icon, tint) = when (state) {
        State.Running -> return CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
        State.Waiting -> Icons.Default.Schedule to colors.outline
        State.Works -> Icons.Default.CheckCircle to colors.primary
        State.Partly -> Icons.Default.WarningAmber to colors.tertiary
        State.Fails -> Icons.Default.Error to colors.error
        State.Skipped -> Icons.Default.RemoveCircleOutline to colors.outline
    }
    Icon(icon, stringResource(name(state)), Modifier.size(20.dp), tint = tint)
}

private fun name(state: State): Int = when (state) {
    State.Waiting -> R.string.check_state_waiting
    State.Running -> R.string.check_state_running
    State.Works -> R.string.check_state_works
    State.Partly -> R.string.check_state_partly
    State.Fails -> R.string.check_state_fails
    State.Skipped -> R.string.check_state_skipped
}

/** The results as text to send to someone: every line, with what Twitch said, through [Redactor] once more. */
private fun report(context: Context, results: Map<CheckItem, CheckResult>): String {
    val lines = CheckItem.entries.mapNotNull { item ->
        val result = results[item] ?: return@mapNotNull null
        val detail = when (val d = result.detail) {
            is UiText.Res -> context.getString(d.id, *d.args.toTypedArray())
            is UiText.Raw -> d.text
            null -> null
        }
        listOfNotNull("${context.getString(item.title)}: ${context.getString(name(result.state))}", detail, result.words).joinToString(" | ")
    }
    val title = "Ultraviolet ${BuildConfig.VERSION_NAME} (${BuildConfig.BUILD_ID}), ${context.getString(R.string.check_title)}"
    return Redactor.redact((listOf(title, "") + lines).joinToString("\n"))
}

private fun share(context: Context, text: String) {
    val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
    context.startActivity(Intent.createChooser(send, context.getString(R.string.check_share)))
}

private fun copy(context: Context, text: String) {
    context.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText(context.getString(R.string.check_title), text))
}
