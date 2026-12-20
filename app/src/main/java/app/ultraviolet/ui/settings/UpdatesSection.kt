package app.ultraviolet.ui.settings

import android.content.Context
import android.content.Intent
import android.provider.Settings
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.ultraviolet.BuildConfig
import app.ultraviolet.R
import app.ultraviolet.ui.common.rememberIsInPip
import app.ultraviolet.update.AppUpdates
import app.ultraviolet.update.AvailableUpdate
import app.ultraviolet.update.UpdateFailure
import app.ultraviolet.update.UpdatePrefs
import app.ultraviolet.update.UpdateState
import app.ultraviolet.update.UpdateWorker
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class UpdatesViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val updates: AppUpdates,
) : ViewModel() {
    val prefs = updates.prefs.stateIn(viewModelScope, SharingStarted.Eagerly, UpdatePrefs())
    val state = updates.state
    val promptRequested = updates.promptRequested

    fun canInstall() = updates.canInstall()
    fun checkNow() = viewModelScope.launch { updates.check(force = true) }
    fun install(u: AvailableUpdate) = viewModelScope.launch { updates.install(u) }
    fun skip(u: AvailableUpdate) = viewModelScope.launch { updates.skip(u.version) }
    fun later(u: AvailableUpdate) = viewModelScope.launch { updates.snooze(u.version) }
    fun setAutoCheck(on: Boolean) = viewModelScope.launch { updates.setAutoCheck(on) }
    fun setIncludeBetas(on: Boolean) = viewModelScope.launch { updates.setIncludeBetas(on) }
    fun setToken(token: String) = viewModelScope.launch { updates.setToken(token) }
    suspend fun mayPrompt(u: AvailableUpdate) = updates.mayPrompt(u)

    /** App start: keep the daily check scheduled and look for an update (at most every few hours). */
    fun start() = viewModelScope.launch {
        if (!AppUpdates.supported) return@launch
        UpdateWorker.schedule(context, updates.current().autoCheck)
        updates.check()
    }
}

/** Settings › Updates: install newer releases from GitHub in the app (AppUpdates). */
internal fun LazyListScope.updatesSettings() {
    item { UpdatesSection() }
}

@Composable
private fun UpdatesSection(vm: UpdatesViewModel = hiltViewModel()) {
    val prefs by vm.prefs.collectAsStateWithLifecycle()
    val state by vm.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var tokenDialog by remember { mutableStateOf(false) }
    var canInstall by remember { mutableStateOf(vm.canInstall()) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { canInstall = vm.canInstall() }
    Column {
        Text(
            stringResource(R.string.update_installed, BuildConfig.VERSION_NAME, BuildConfig.BUILD_ID),
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
        )
        if (!AppUpdates.supported) {
            Text(
                stringResource(R.string.update_debug_build),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            )
            return@Column
        }
        UpdateStatus(state, canInstall, onCheck = vm::checkNow, onInstall = { vm.install(it) }, context = context)
        HorizontalDivider(Modifier.padding(vertical = 8.dp))
        SwitchRow(stringResource(R.string.update_auto_check), stringResource(R.string.update_auto_check_summary), prefs.autoCheck) {
            vm.setAutoCheck(it)
        }
        SwitchRow(stringResource(R.string.update_betas), stringResource(R.string.update_betas_summary), prefs.includeBetas) {
            vm.setIncludeBetas(it)
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.update_token), style = MaterialTheme.typography.titleMedium)
                Text(
                    stringResource(if (prefs.hasToken) R.string.update_token_set else R.string.update_token_summary),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            TextButton(onClick = { tokenDialog = true }) {
                Text(stringResource(if (prefs.hasToken) R.string.update_token_change else R.string.update_token_add))
            }
        }
    }
    if (tokenDialog) TokenDialog(hasToken = prefs.hasToken, onSave = { vm.setToken(it); tokenDialog = false }, onDismiss = { tokenDialog = false })
}

/** The check / download / install part, shared by the Settings page and the update prompt. */
@Composable
private fun UpdateStatus(
    state: UpdateState,
    canInstall: Boolean,
    onCheck: () -> Unit,
    onInstall: (AvailableUpdate) -> Unit,
    context: Context,
) {
    Column(Modifier.padding(horizontal = 16.dp, vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        when (state) {
            UpdateState.Idle -> Unit
            UpdateState.Checking -> {
                Text(stringResource(R.string.update_checking), style = MaterialTheme.typography.bodyMedium)
                LinearProgressIndicator(Modifier.fillMaxWidth())
            }
            UpdateState.UpToDate -> Text(stringResource(R.string.update_up_to_date), style = MaterialTheme.typography.bodyMedium)
            is UpdateState.Available -> {
                Text(stringResource(R.string.update_available, state.update.version), style = MaterialTheme.typography.titleMedium)
                if (!canInstall) UnknownSourcesNote(context)
                Button(onClick = { onInstall(state.update) }, enabled = canInstall) { Text(stringResource(R.string.update_install)) }
            }
            is UpdateState.Downloading -> {
                Text(stringResource(R.string.update_downloading, state.update.version), style = MaterialTheme.typography.bodyMedium)
                val p = state.progress
                if (p != null) LinearProgressIndicator(progress = { p }, modifier = Modifier.fillMaxWidth())
                else LinearProgressIndicator(Modifier.fillMaxWidth())
            }
            is UpdateState.Installing -> {
                Text(stringResource(R.string.update_installing), style = MaterialTheme.typography.bodyMedium)
                // Android's confirmation can be lost (its notification swiped away): start the install over.
                TextButton(onClick = { onInstall(state.update) }, enabled = canInstall) { Text(stringResource(R.string.update_install_again)) }
            }
            is UpdateState.Failed -> {
                Text(
                    stringResource(failureText(state.reason)),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error,
                )
                state.update?.let { u ->
                    if (!canInstall) UnknownSourcesNote(context)
                    Button(onClick = { onInstall(u) }, enabled = canInstall) { Text(stringResource(R.string.update_retry)) }
                }
            }
        }
        if (state !is UpdateState.Checking && state !is UpdateState.Downloading && state !is UpdateState.Installing) {
            OutlinedButton(onClick = onCheck) { Text(stringResource(R.string.update_check_now)) }
        }
    }
}

@Composable
private fun UnknownSourcesNote(context: Context) {
    Text(stringResource(R.string.update_allow_install), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
    TextButton(onClick = { openUnknownSources(context) }) { Text(stringResource(R.string.update_allow_install_open)) }
}

private fun openUnknownSources(context: Context) {
    runCatching {
        context.startActivity(
            Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, "package:${context.packageName}".toUri()).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    }
}

private fun failureText(reason: UpdateFailure) = when (reason) {
    UpdateFailure.NeedsToken -> R.string.update_fail_needs_token
    UpdateFailure.BadToken -> R.string.update_fail_bad_token
    UpdateFailure.RateLimited -> R.string.update_fail_rate_limited
    UpdateFailure.Network -> R.string.update_fail_network
    UpdateFailure.Corrupt -> R.string.update_fail_corrupt
    UpdateFailure.InstallFailed -> R.string.update_fail_install
    UpdateFailure.Cancelled -> R.string.update_fail_cancelled
}

@Composable
private fun TokenDialog(hasToken: Boolean, onSave: (String) -> Unit, onDismiss: () -> Unit) {
    var text by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.update_token)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.update_token_help), style = MaterialTheme.typography.bodyMedium)
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    singleLine = true,
                    label = { Text(stringResource(R.string.update_token)) },
                    visualTransformation = PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = { TextButton(onClick = { onSave(text) }, enabled = text.isNotBlank()) { Text(stringResource(R.string.update_token_save)) } },
        dismissButton = {
            Row {
                if (hasToken) TextButton(onClick = { onSave("") }) { Text(stringResource(R.string.update_token_remove)) }
                TextButton(onClick = onDismiss) { Text(stringResource(android.R.string.cancel)) }
            }
        },
    )
}

/**
 * A newer release: a small chip at the top right (under the screens' top bars), not a dialog over the app. Tapping it
 * opens the release notes and Update / Skip / Later; its × puts it off like "Later". After a few seconds it shrinks to
 * its icon. The update notification, tapped, opens the notes at once (the user asked for them). [hold]: another
 * prompt is showing; this one waits for it to close.
 */
@Composable
fun UpdatePrompt(hold: Boolean = false, vm: UpdatesViewModel = hiltViewModel()) {
    if (!AppUpdates.supported) return
    LaunchedEffect(Unit) { vm.start() }
    val state by vm.state.collectAsStateWithLifecycle()
    val requested by vm.promptRequested.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var shownFor by remember { mutableStateOf<String?>(null) }
    var dismissed by remember { mutableStateOf(false) }
    var open by remember { mutableStateOf(false) }
    var canInstall by remember { mutableStateOf(vm.canInstall()) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { canInstall = vm.canInstall() }
    val inPip = rememberIsInPip()

    val offered = (state as? UpdateState.Available)?.update
    LaunchedEffect(offered, requested) {
        if (offered == null) {
            // From the notification, but this process doesn't know the update yet: look (the answer reruns this).
            if (requested && state !is UpdateState.Checking) vm.checkNow()
            return@LaunchedEffect
        }
        if (requested || (offered.version != shownFor && vm.mayPrompt(offered))) {
            shownFor = offered.version
            dismissed = false
            open = requested
        }
    }
    val update = when (val s = state) {
        is UpdateState.Available -> s.update
        is UpdateState.Downloading -> s.update
        is UpdateState.Installing -> s.update
        is UpdateState.Failed -> s.update
        else -> null
    }
    if (hold || inPip || update == null || update.version != shownFor) return
    val busy = state is UpdateState.Downloading
    val putOff = { vm.later(update); dismissed = true; open = false; vm.promptRequested.value = false }
    if (!open) {
        if (!dismissed) UpdateChip(state, update, onOpen = { open = true }, onDismiss = putOff)
        return
    }
    // While Android's installer waits for the user the dialog can still be closed: its confirmation may never come
    // back (a swiped-away notification). Closed then, the chip stays as the way back to it.
    val close = { open = false; vm.promptRequested.value = false }
    AlertDialog(
        onDismissRequest = { if (!busy) { if (state is UpdateState.Available) putOff() else close() } },
        title = { Text(stringResource(R.string.update_available, update.version)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (update.notes.isNotBlank()) {
                    Text(
                        ReleaseNotes.plain(update.notes),
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.heightIn(max = 280.dp).verticalScroll(rememberScrollState()),
                    )
                }
                if (state !is UpdateState.Available) UpdateStatus(state, canInstall, onCheck = vm::checkNow, onInstall = { vm.install(it) }, context = context)
                else if (!canInstall) UnknownSourcesNote(context)
            }
        },
        confirmButton = {
            if (state is UpdateState.Available) {
                TextButton(onClick = { vm.install(update) }, enabled = canInstall) { Text(stringResource(R.string.update_install)) }
            } else if (!busy) {
                TextButton(onClick = close) { Text(stringResource(R.string.update_close)) }
            }
        },
        dismissButton = {
            if (state is UpdateState.Available) {
                Row {
                    TextButton(onClick = { vm.skip(update); dismissed = true; close() }) { Text(stringResource(R.string.update_skip)) }
                    TextButton(onClick = putOff) { Text(stringResource(R.string.update_later)) }
                }
            }
        },
    )
}

/** The small top-right chip: icon and "Update 1.2.3" with a ×, shrinking to the icon alone after [CHIP_SHRINK_MS]. */
@Composable
private fun UpdateChip(state: UpdateState, update: AvailableUpdate, onOpen: () -> Unit, onDismiss: () -> Unit) {
    var compact by remember(update.version) { mutableStateOf(false) }
    LaunchedEffect(update.version) { delay(CHIP_SHRINK_MS); compact = true }
    Box(
        Modifier.fillMaxSize()
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.End))
            .padding(top = 64.dp, end = 8.dp),
        contentAlignment = Alignment.TopEnd,
    ) {
        Surface(
            shape = CircleShape,
            color = MaterialTheme.colorScheme.secondaryContainer,
            contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
            shadowElevation = 3.dp,
            modifier = Modifier.animateContentSize(),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Row(
                    Modifier.clickable(onClickLabel = stringResource(R.string.update_available, update.version), onClick = onOpen)
                        .padding(start = 8.dp, end = if (compact) 8.dp else 4.dp, top = 6.dp, bottom = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val progress = (state as? UpdateState.Downloading)?.progress
                    if (state is UpdateState.Downloading) {
                        if (progress != null) CircularProgressIndicator(progress = { progress }, modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                        else CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                    } else {
                        Icon(Icons.Default.SystemUpdate, contentDescription = if (compact) stringResource(R.string.update_available, update.version) else null, modifier = Modifier.size(18.dp))
                    }
                    if (!compact) {
                        Text(
                            stringResource(R.string.update_chip, update.version),
                            style = MaterialTheme.typography.labelMedium,
                            maxLines = 1,
                            modifier = Modifier.padding(start = 6.dp),
                        )
                    }
                }
                if (!compact && state is UpdateState.Available) {
                    Icon(
                        Icons.Default.Close,
                        contentDescription = stringResource(R.string.update_later),
                        modifier = Modifier.clip(CircleShape).clickable(onClick = onDismiss).padding(6.dp).size(16.dp),
                    )
                }
            }
        }
    }
}

private const val CHIP_SHRINK_MS = 6_000L

/** Release notes are the changelog's Markdown: shown as plain text, headings and bold markers taken out. */
internal object ReleaseNotes {
    fun plain(md: String, max: Int = 4000): String = md.lineSequence()
        .map { line -> line.replace(Regex("^#{1,6}\\s*"), "").replace("**", "").replace(Regex("^(\\s*)- "), "$1• ") }
        .joinToString("\n")
        .trim()
        .let { if (it.length > max) it.take(max).trimEnd() + "…" else it }
}
