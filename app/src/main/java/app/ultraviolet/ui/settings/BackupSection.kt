package app.ultraviolet.ui.settings

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.ultraviolet.BuildConfig
import app.ultraviolet.R
import app.ultraviolet.backup.SettingsBackup
import app.ultraviolet.debug.DebugLog
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.time.LocalDate
import javax.inject.Inject

@HiltViewModel
class BackupViewModel @Inject constructor(@ApplicationContext private val context: Context) : ViewModel() {
    sealed interface Status {
        data class Saved(val count: Int) : Status
        data class Staged(val count: Int) : Status
        data object NotABackup : Status
        data class Failed(val message: String) : Status
    }

    private val _status = MutableStateFlow<Status?>(null)
    val status: StateFlow<Status?> = _status.asStateFlow()

    private val dataStores get() = File(context.filesDir, "datastore")
    /** Unpacked from the picked file, waiting for the user's yes. Nothing reads it at start. */
    private val staging get() = File(context.filesDir, "restore_pending")
    /** What the next start puts in place (UltravioletApp.onCreate): only a restore the user confirmed. */
    private val confirmed get() = File(context.filesDir, "restore")

    fun fileName(): String = "ultraviolet-backup-${LocalDate.now()}.zip"

    fun export(uri: Uri) = viewModelScope.launch {
        _status.value = runCatching {
            withContext(Dispatchers.IO) {
                context.contentResolver.openOutputStream(uri, "wt")!!.use { SettingsBackup.export(dataStores, it, BuildConfig.VERSION_NAME) }
            }
        }.fold({ DebugLog.log("backup", "Backup saved (${it.size} stores)"); Status.Saved(it.size) }, { Status.Failed(it.javaClass.simpleName) })
    }

    fun stage(uri: Uri) = viewModelScope.launch {
        _status.value = runCatching {
            withContext(Dispatchers.IO) { context.contentResolver.openInputStream(uri)!!.use { SettingsBackup.stage(it, staging) } }
        }.fold(
            { r ->
                when (r) {
                    is SettingsBackup.StageResult.Ok -> Status.Staged(r.stores.size)
                    SettingsBackup.StageResult.NotABackup, SettingsBackup.StageResult.Empty -> Status.NotABackup
                }
            },
            { Status.Failed(it.javaClass.simpleName) },
        )
    }

    /**
     * The user said yes: the unpacked files become the restore the next start puts in place. Until then they sit
     * where no start looks, so closing the app on the question (or a file that broke off halfway) restores nothing.
     * False, with a note, when they couldn't be handed over.
     */
    fun confirmRestore(): Boolean {
        val ok = runCatching {
            confirmed.deleteRecursively()
            staging.renameTo(confirmed)
        }.getOrDefault(false)
        if (!ok) {
            runCatching { staging.deleteRecursively() }
            _status.value = Status.Failed("restore")
        }
        return ok
    }

    /** The staged restore isn't wanted after all. */
    fun cancelRestore() = viewModelScope.launch {
        withContext(Dispatchers.IO) {
            staging.deleteRecursively()
            confirmed.deleteRecursively() // confirmed, but the restart didn't happen
        }
        _status.value = null
    }

    fun shown() {
        if (_status.value !is Status.Staged) _status.value = null
    }
}

/** Settings › Backup & restore (backup/SettingsBackup.kt). */
internal fun LazyListScope.backupSettings() {
    item { BackupSection() }
}

@Composable
private fun BackupSection(vm: BackupViewModel = hiltViewModel()) {
    val status by vm.status.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri -> uri?.let(vm::export) }
    val open = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> uri?.let(vm::stage) }
    Column(Modifier.padding(vertical = 8.dp)) {
        Label(stringResource(R.string.backup_title), stringResource(R.string.backup_summary))
        Row(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { save.launch(vm.fileName()) }) { Text(stringResource(R.string.backup_save)) }
            OutlinedButton(onClick = { open.launch(arrayOf("application/zip", "application/octet-stream", "*/*")) }) { Text(stringResource(R.string.backup_restore)) }
        }
        when (val s = status) {
            is BackupViewModel.Status.Saved -> Note(stringResource(R.string.backup_saved, s.count))
            BackupViewModel.Status.NotABackup -> Note(stringResource(R.string.backup_not_a_backup), error = true)
            is BackupViewModel.Status.Failed -> Note(stringResource(R.string.backup_failed, s.message), error = true)
            else -> Unit
        }
    }
    (status as? BackupViewModel.Status.Staged)?.let { s ->
        AlertDialog(
            onDismissRequest = { vm.cancelRestore() },
            title = { Text(stringResource(R.string.backup_restore_title)) },
            text = { Text(stringResource(R.string.backup_restore_text, s.count)) },
            confirmButton = { TextButton(onClick = { if (vm.confirmRestore()) restart(context) }) { Text(stringResource(R.string.backup_restart)) } },
            dismissButton = { TextButton(onClick = { vm.cancelRestore() }) { Text(stringResource(android.R.string.cancel)) } },
        )
    }
}

@Composable
private fun Note(text: String, error: Boolean = false) {
    Text(
        text,
        style = MaterialTheme.typography.bodySmall,
        color = if (error) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 16.dp),
    )
}

/** Starts the app anew, so the staged restore goes in before any setting is read (UltravioletApp.onCreate). */
private fun restart(context: Context) {
    val launch = context.packageManager.getLaunchIntentForPackage(context.packageName) ?: return
    val intent = Intent.makeRestartActivityTask(launch.component)
    context.startActivity(intent)
    (context as? Activity)?.finishAffinity()
    Runtime.getRuntime().exit(0)
}
