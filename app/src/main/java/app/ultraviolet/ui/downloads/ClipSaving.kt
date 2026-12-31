package app.ultraviolet.ui.downloads

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.DownloadDone
import androidx.compose.material.icons.filled.HourglassEmpty
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.ultraviolet.R
import app.ultraviolet.background.screenScope
import app.ultraviolet.downloads.ClipFiles
import app.ultraviolet.downloads.ClipSave
import app.ultraviolet.downloads.ClipSaves
import app.ultraviolet.downloads.ClipToSave
import app.ultraviolet.ui.common.AppDropdownMenu
import app.ultraviolet.ui.common.AppMenuItem
import app.ultraviolet.ui.common.MenuEntry
import app.ultraviolet.ui.common.WhileOpen
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject

@HiltViewModel
class ClipSavingViewModel @Inject constructor(val saves: ClipSaves) : ViewModel(screenScope())

/** The clip player's button: saves [clip] with a tap, then shows how far it is, with a menu to open, share or cancel it. */
@Composable
fun ClipSaveIcon(clip: ClipToSave, onOpen: (Boolean) -> Unit, vm: ClipSavingViewModel = hiltViewModel()) {
    val state = clipSave(vm, clip.id)
    val save = rememberClipSaver(vm, clip)
    val context = LocalContext.current
    var open by remember(clip.id) { mutableStateOf(false) }
    WhileOpen(open, onOpen)
    Box {
        val label = stateText(state)
        IconButton(onClick = { if (state == ClipSave.None) save() else open = true }) {
            when (state) {
                ClipSave.None -> Icon(Icons.Default.Download, label, tint = Color.White)
                ClipSave.Waiting -> Icon(Icons.Default.HourglassEmpty, label, tint = Color.White)
                is ClipSave.Saved -> Icon(Icons.Default.DownloadDone, label, tint = Color.White)
                is ClipSave.Saving -> {
                    val ring = Modifier.size(22.dp).semantics { contentDescription = label }
                    val percent = state.percent
                    if (percent == null) CircularProgressIndicator(ring, color = Color.White, strokeWidth = 2.dp)
                    else CircularProgressIndicator({ percent / 100f }, ring, color = Color.White, trackColor = Color.White.copy(alpha = 0.3f), strokeWidth = 2.dp)
                }
            }
        }
        // (Not left open and empty when saving ends without a file.)
        AppDropdownMenu(open && state != ClipSave.None, onDismissRequest = { open = false }) {
            AppMenuItem(text = { Text(label) }, onClick = {}, enabled = false)
            if (state is ClipSave.Saved) {
                MenuEntry(R.string.clip_save_open, Icons.Default.PlayArrow) { open = false; openVideo(context, state.uri) }
                MenuEntry(R.string.clip_save_share, Icons.Default.Share) { open = false; shareVideo(context, state.uri) }
            } else {
                MenuEntry(R.string.cancel, Icons.Default.Close) { open = false; vm.saves.cancel(clip.id) }
            }
        }
    }
}

/** The same as a text button, for a clip made just now: its text says how far it is, and once saved it shares the video. */
@Composable
fun ClipSaveButton(clip: ClipToSave, modifier: Modifier = Modifier, vm: ClipSavingViewModel = hiltViewModel()) {
    val state = clipSave(vm, clip.id)
    val save = rememberClipSaver(vm, clip)
    val context = LocalContext.current
    TextButton(
        onClick = { if (state is ClipSave.Saved) shareVideo(context, state.uri) else save() },
        enabled = state == ClipSave.None || state is ClipSave.Saved,
        modifier = modifier,
    ) { Text(if (state is ClipSave.Saved) stringResource(R.string.clip_save_share) else stateText(state)) }
}

@Composable
private fun clipSave(vm: ClipSavingViewModel, id: String): ClipSave {
    val state by remember(vm, id) { vm.saves.state(id) }.collectAsStateWithLifecycle(ClipSave.None)
    return state
}

@Composable
private fun stateText(state: ClipSave): String = when (state) {
    ClipSave.None -> stringResource(R.string.clip_save)
    ClipSave.Waiting -> stringResource(R.string.clip_save_waiting)
    is ClipSave.Saving -> state.percent?.let { stringResource(R.string.clip_save_percent, it) } ?: stringResource(R.string.clip_save_saving)
    is ClipSave.Saved -> stringResource(R.string.clip_save_done)
}

/** Saves [clip] when called; Android 8 and 9 ask for the storage permission first. */
@Composable
private fun rememberClipSaver(vm: ClipSavingViewModel, clip: ClipToSave): () -> Unit {
    val context = LocalContext.current
    val asked by rememberUpdatedState(clip)
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) vm.saves.save(asked) else Toast.makeText(context, R.string.clip_save_no_permission, Toast.LENGTH_LONG).show()
    }
    return {
        val needed = Manifest.permission.WRITE_EXTERNAL_STORAGE
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q && ContextCompat.checkSelfPermission(context, needed) != PackageManager.PERMISSION_GRANTED) {
            permission.launch(needed)
        } else {
            vm.saves.save(asked)
        }
    }
}

private fun openVideo(context: Context, uri: Uri) {
    val view = Intent(Intent.ACTION_VIEW).setDataAndType(uri, ClipFiles.MIME).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    try {
        context.startActivity(view)
    } catch (_: ActivityNotFoundException) {
        Toast.makeText(context, R.string.clip_save_no_player, Toast.LENGTH_LONG).show()
    }
}

private fun shareVideo(context: Context, uri: Uri) {
    val send = Intent(Intent.ACTION_SEND).setType(ClipFiles.MIME).putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    // (The chooser passes the permission to read on only from its clip data.)
    send.clipData = android.content.ClipData.newRawUri(null, uri)
    context.startActivity(Intent.createChooser(send, null))
}
