package app.ultraviolet.ui.settings

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.ultraviolet.R
import app.ultraviolet.backup.CopyKeeper
import app.ultraviolet.backup.FolderBackups
import app.ultraviolet.backup.FolderCopies
import app.ultraviolet.backup.FolderState
import app.ultraviolet.backup.SettingsBackup
import app.ultraviolet.debug.DebugLog
import app.ultraviolet.settings.AppDateTime
import app.ultraviolet.storage.SafetyCopies
import app.ultraviolet.twitch.catching
import app.ultraviolet.twitch.orElse
import app.ultraviolet.ui.common.ConfirmDialog
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate
import javax.inject.Inject

@HiltViewModel
class BackupViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val keeper: CopyKeeper,
    private val folderBackups: FolderBackups,
) : ViewModel() {
    sealed interface Status {
        data class Saved(val count: Int) : Status
        /** The file doesn't hold what was written to it. */
        data object NotWhole : Status
        /** [damaged] more parts of it can't be used. */
        data class Staged(val count: Int, val damaged: Int) : Status
        data object NotABackup : Status
        data class Failed(val message: String) : Status
    }

    private val _status = MutableStateFlow<Status?>(null)
    val status: StateFlow<Status?> = _status.asStateFlow()
    private val _copies = MutableStateFlow<List<SafetyCopies.Copy>>(emptyList())
    /** The copies kept on the phone, newest first. */
    val copies: StateFlow<List<SafetyCopies.Copy>> = _copies.asStateFlow()

    private val backup get() = keeper.backup

    /** The automatic backups' folder as it is now. */
    data class Folder(val name: String? = null, val files: List<FolderCopies.Entry> = emptyList())

    val folderState: StateFlow<FolderState?> = folderBackups.state
    private val _folder = MutableStateFlow(Folder())
    val folder: StateFlow<Folder> = _folder.asStateFlow()
    private val _saving = MutableStateFlow(false)
    val saving: StateFlow<Boolean> = _saving.asStateFlow()
    /** Why the folder just picked can't be used. */
    private val _refused = MutableStateFlow<String?>(null)
    val refused: StateFlow<String?> = _refused.asStateFlow()

    init {
        viewModelScope.launch { readCopies() }
        viewModelScope.launch { folderBackups.load() }
    }

    /** What is in the folder may change elsewhere: read when the section shows and after every backup. */
    suspend fun readFolder() {
        _folder.value = Folder(folderBackups.folderName(), folderBackups.files())
    }

    fun chooseFolder(uri: Uri) = withFolder { folderBackups.choose(uri) }

    fun backUpNow() = withFolder { folderBackups.save(force = true) }

    fun turnFolderOff() = withFolder { folderBackups.turnOff() }

    private fun withFolder(work: suspend () -> Unit) {
        if (_saving.value) return
        _saving.value = true
        viewModelScope.launch {
            _refused.value = null
            try {
                catching { work() }.orElse { _refused.value = it.javaClass.simpleName }
            } finally {
                _saving.value = false
            }
        }
    }

    private suspend fun readCopies() {
        _copies.value = withContext(Dispatchers.IO) { backup.copies.list() }
    }

    fun fileName(): String = "ultraviolet-backup-${LocalDate.now()}.zip"

    fun export(uri: Uri) = viewModelScope.launch {
        _status.value = catching {
            val (bytes, count) = keeper.forFile()
            withContext(Dispatchers.IO) {
                context.contentResolver.openOutputStream(uri, "wt")!!.use { it.write(bytes) }
                // A full disk or a cloud folder's app can lose the end of it without a word: noticed now, not when it
                // is needed. (One that can't be read back at once isn't known to be wrong.)
                val written = runCatching { context.contentResolver.openInputStream(uri)?.use { it.readBytes() } }.getOrNull()
                if (written != null && !written.contentEquals(bytes)) Status.NotWhole else Status.Saved(count)
            }
        }.orElse { Status.Failed(it.javaClass.simpleName) }
        DebugLog.log("backup", "Backup: ${_status.value}")
    }

    fun stage(uri: Uri) = stage { SettingsBackup.stage(context.contentResolver.openInputStream(uri)!!, backup.staging, current = backup.stores) }

    /** One of the phone's own copies. */
    fun stage(copy: SafetyCopies.Copy) = stage { SettingsBackup.stage(copy.file.inputStream(), backup.staging, onPhone = true) }

    private fun stage(read: () -> SettingsBackup.StageResult) = viewModelScope.launch {
        _status.value = catching { withContext(Dispatchers.IO) { read() } }.fold(
            { r ->
                when (r) {
                    is SettingsBackup.StageResult.Ok -> Status.Staged(r.parts.size, r.damaged)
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
        val ok = runCatching { backup.confirm() }.isSuccess
        if (!ok) {
            runCatching { backup.cancel() }
            _status.value = Status.Failed("restore")
        }
        return ok
    }

    /** The staged restore isn't wanted after all (or it is confirmed, but the restart didn't happen). */
    fun cancelRestore() = viewModelScope.launch {
        withContext(Dispatchers.IO) { backup.cancel() }
        _status.value = null
    }

    fun deleteCopies() = viewModelScope.launch {
        withContext(Dispatchers.IO) { backup.deleteCopies() }
        readCopies()
    }
}

/** Settings › Backup & restore (backup/SettingsBackup.kt). */
internal fun LazyListScope.backupSettings() {
    item { BackupSection() }
    item { FolderSection() }
    item { CopiesSection() }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun BackupSection(vm: BackupViewModel = hiltViewModel()) {
    val status by vm.status.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri -> uri?.let(vm::export) }
    val open = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> uri?.let(vm::stage) }
    Column {
        Label(stringResource(R.string.backup_title), stringResource(R.string.backup_summary))
        FlowRow(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { save.launch(vm.fileName()) }) { Text(stringResource(R.string.backup_save)) }
            OutlinedButton(onClick = { open.launch(arrayOf("application/zip", "application/octet-stream", "*/*")) }) { Text(stringResource(R.string.backup_restore)) }
        }
        when (val s = status) {
            is BackupViewModel.Status.Saved -> Hint(pluralStringResource(R.plurals.backup_saved, s.count, s.count))
            BackupViewModel.Status.NotWhole -> Hint(stringResource(R.string.backup_not_whole), error = true)
            BackupViewModel.Status.NotABackup -> Hint(stringResource(R.string.backup_not_a_backup), error = true)
            is BackupViewModel.Status.Failed -> Hint(stringResource(R.string.backup_failed, s.message), error = true)
            else -> Unit
        }
    }
    (status as? BackupViewModel.Status.Staged)?.let { s ->
        AlertDialog(
            onDismissRequest = { vm.cancelRestore() },
            title = { Text(stringResource(R.string.backup_restore_title)) },
            text = {
                Text(
                    listOfNotNull(
                        pluralStringResource(R.plurals.backup_restore_text, s.count, s.count),
                        if (s.damaged > 0) pluralStringResource(R.plurals.backup_restore_damaged, s.damaged, s.damaged) else null,
                    ).joinToString("\n\n"),
                )
            },
            confirmButton = { TextButton(onClick = { if (vm.confirmRestore()) restart(context) }) { Text(stringResource(R.string.backup_restart)) } },
            dismissButton = { TextButton(onClick = { vm.cancelRestore() }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

/** Automatic backups to a folder (backup/FolderBackups). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FolderSection(vm: BackupViewModel = hiltViewModel()) {
    val state by vm.folderState.collectAsStateWithLifecycle()
    val folder by vm.folder.collectAsStateWithLifecycle()
    val saving by vm.saving.collectAsStateWithLifecycle()
    val refused by vm.refused.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri -> uri?.let(vm::chooseFolder) }
    LaunchedEffect(state?.folder, state?.last, state?.savedAt, state?.problem) { vm.readFolder() }
    Column {
        Label(stringResource(R.string.folder_backup), stringResource(R.string.folder_backup_summary))
        val s = state ?: return@Column
        val uri = s.folder
        if (uri != null) {
            folder.name?.let { Hint(stringResource(R.string.folder_backup_folder, it)) }
            val saved = s.savedAt
            when {
                saving -> Hint(stringResource(R.string.folder_backup_busy))
                s.problem == FolderState.Problem.NoFolder -> Hint(stringResource(R.string.folder_backup_no_folder), error = true)
                s.problem == FolderState.Problem.NotSaved -> Hint(stringResource(R.string.folder_backup_not_saved), error = true)
            }
            if (saved != null) Hint(stringResource(R.string.folder_backup_last, AppDateTime.full(context, saved)))
            if (FolderBackups.onPhone(uri)) Hint(stringResource(R.string.folder_backup_on_phone))
        }
        refused?.let { Hint(stringResource(R.string.folder_backup_not_chosen, it), error = true) }
        FlowRow(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (uri == null) {
                Button(onClick = { pick.launch(null) }, enabled = !saving) { Text(stringResource(R.string.folder_backup_choose)) }
            } else {
                Button(onClick = { vm.backUpNow() }, enabled = !saving) { Text(stringResource(R.string.folder_backup_now)) }
                OutlinedButton(onClick = { pick.launch(null) }, enabled = !saving) { Text(stringResource(R.string.folder_backup_change)) }
                TextButton(onClick = { vm.turnFolderOff() }, enabled = !saving) { Text(stringResource(R.string.folder_backup_off)) }
            }
        }
        if (uri != null) {
            folder.files.take(FILES_SHOWN).forEach { f ->
                val from = if (f.tag == s.tag) R.string.folder_backup_mine else R.string.folder_backup_other
                LinkRow(AppDateTime.full(context, f.atMs), stringResource(from)) { vm.stage(f.id.toUri()) }
            }
        }
    }
}

/** Older ones, of phones and installs gone by, are still in the folder for "Restore…". */
private const val FILES_SHOWN = 12

/** What the app keeps by itself (backup/CopyKeeper). */
@Composable
private fun CopiesSection(vm: BackupViewModel = hiltViewModel()) {
    val copies by vm.copies.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var deleting by remember { mutableStateOf(false) }
    Column {
        Label(stringResource(R.string.backup_copies), stringResource(R.string.backup_copies_summary))
        if (copies.isEmpty()) Hint(stringResource(R.string.backup_copies_none))
        copies.forEach { c -> LinkRow(AppDateTime.full(context, c.atMs), stringResource(reasonLabel(c.reason))) { vm.stage(c) } }
        if (copies.isNotEmpty()) {
            OutlinedButton(onClick = { deleting = true }, modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                Text(stringResource(R.string.backup_copies_delete))
            }
        }
    }
    if (deleting) {
        ConfirmDialog(
            stringResource(R.string.backup_copies_delete),
            stringResource(R.string.backup_copies_delete_text),
            stringResource(R.string.delete),
            onConfirm = { vm.deleteCopies() },
            onDismiss = { deleting = false },
        )
    }
}

@StringRes
private fun reasonLabel(reason: SafetyCopies.Reason): Int = when (reason) {
    SafetyCopies.Reason.Daily -> R.string.backup_copy_daily
    SafetyCopies.Reason.Restore -> R.string.backup_copy_restore
    SafetyCopies.Reason.Logout -> R.string.backup_copy_logout
}

/** Starts the app anew, so the staged restore goes in before any setting is read (UltravioletApp.onCreate). */
private fun restart(context: Context) {
    val launch = context.packageManager.getLaunchIntentForPackage(context.packageName) ?: return
    val intent = Intent.makeRestartActivityTask(launch.component)
    context.startActivity(intent)
    (context as? Activity)?.finishAffinity()
    Runtime.getRuntime().exit(0)
}
