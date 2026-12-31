package app.ultraviolet.ui.downloads

import android.text.format.Formatter
import android.widget.Toast
import androidx.annotation.OptIn
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.DownloadDone
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.offline.Download
import app.ultraviolet.R
import app.ultraviolet.background.screenScope
import app.ultraviolet.downloads.VideoDownloads
import app.ultraviolet.ui.common.AppMenuItem
import app.ultraviolet.ui.common.ConfirmDialog
import app.ultraviolet.ui.common.EmptyState
import app.ultraviolet.ui.common.FullScreenDialog
import app.ultraviolet.ui.common.MenuEntry
import app.ultraviolet.ui.common.ProgressBar
import app.ultraviolet.ui.nav.LocalAppActions
import app.ultraviolet.ui.video.VideoPlayerViewModel
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.delay
import javax.inject.Inject

@HiltViewModel
class DownloadsViewModel @Inject constructor(val downloads: VideoDownloads) : ViewModel(screenScope())

/** The video gear menu's part: download in a quality, or the download's state and Delete. */
@Composable
fun DownloadMenuSection(vm: VideoPlayerViewModel, close: () -> Unit) {
    val item by vm.download.collectAsStateWithLifecycle()
    val context = LocalContext.current
    HorizontalDivider()
    val d = item
    if (d == null || d.failed) {
        VideoDownloads.HEIGHTS.forEach { h ->
            AppMenuItem(
                text = { Text(stringResource(R.string.downloads_save_in, "${h}p")) },
                leadingIcon = { Icon(Icons.Default.Download, null) },
                onClick = {
                    close()
                    if (d != null) vm.removeDownload()
                    vm.download(h) { problem ->
                        Toast.makeText(context, if (problem == null) R.string.downloads_started else R.string.downloads_failed, Toast.LENGTH_SHORT).show()
                    }
                },
            )
        }
    } else {
        AppMenuItem(
            text = { Text(stateText(d)) },
            leadingIcon = { Icon(if (d.done) Icons.Default.DownloadDone else Icons.Default.Download, null) },
            onClick = close,
        )
        var deleting by remember { mutableStateOf(false) }
        MenuEntry(R.string.downloads_delete, Icons.Default.Delete) { deleting = true }
        if (deleting) DeleteDownloadDialog(d, onConfirm = { close(); vm.removeDownload() }, onDismiss = { deleting = false })
    }
}

/** Asked first: Twitch deletes videos after a while, so what is on the phone may be the only one left. */
@Composable
private fun DeleteDownloadDialog(d: VideoDownloads.Item, onConfirm: () -> Unit, onDismiss: () -> Unit) = ConfirmDialog(
    stringResource(R.string.downloads_delete),
    stringResource(R.string.downloads_delete_text, d.route.title.ifBlank { d.route.id }),
    stringResource(R.string.delete),
    onConfirm = onConfirm,
    onDismiss = onDismiss,
)

/** The home screen menu's Downloads entry; [onOpen] shows the list. */
@Composable
fun DownloadsMenuItem(close: () -> Unit, onOpen: () -> Unit) {
    MenuEntry(R.string.downloads_title, Icons.Default.Download) { close(); onOpen() }
}

/** Every download, newest video first: progress, size, play (a tap) and delete. */
@Composable
fun DownloadsDialog(onDismiss: () -> Unit, vm: DownloadsViewModel = hiltViewModel()) {
    val items by vm.downloads.items.collectAsStateWithLifecycle()
    val openVideo = LocalAppActions.current.openVideo
    val context = LocalContext.current
    // The manager tells only state changes: progress is read again while the list is open.
    LaunchedEffect(Unit) {
        while (true) {
            vm.downloads.refresh()
            delay(1_000)
        }
    }
    val total = items.sumOf { it.bytes }
    var deleting by remember { mutableStateOf<VideoDownloads.Item?>(null) }
    deleting?.let { d -> DeleteDownloadDialog(d, onConfirm = { vm.downloads.remove(d.route.id) }, onDismiss = { deleting = null }) }
    FullScreenDialog(
        stringResource(R.string.downloads_title),
        onDismiss,
        subtitle = if (total > 0) stringResource(R.string.downloads_total, Formatter.formatShortFileSize(context, total)) else null,
    ) {
        if (items.isEmpty()) EmptyState(Icons.Default.Download, null, stringResource(R.string.downloads_empty))
        LazyColumn(Modifier.fillMaxSize()) {
            items(items, key = { it.route.id }) { d ->
                Row(
                    Modifier.fillMaxWidth().clickable { onDismiss(); openVideo(d.route) }.padding(start = 16.dp, top = 8.dp, bottom = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(d.route.title.ifBlank { d.route.id }, style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Text(
                            listOf(d.route.channelName, d.quality, stateText(d), Formatter.formatShortFileSize(context, d.bytes))
                                .filter { it.isNotBlank() }.joinToString(" · "),
                            style = MaterialTheme.typography.bodySmall,
                            color = if (d.failed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        if (!d.done && !d.failed) {
                            ProgressBar({ d.percent / 100f }, Modifier.padding(top = 4.dp))
                        }
                    }
                    IconButton(onClick = { deleting = d }) {
                        Icon(Icons.Default.Delete, stringResource(R.string.downloads_delete))
                    }
                }
                HorizontalDivider()
            }
        }
    }
}

@OptIn(UnstableApi::class)
@Composable
private fun stateText(d: VideoDownloads.Item): String = when {
    d.done -> stringResource(R.string.downloads_done)
    d.failed -> stringResource(R.string.downloads_failed)
    d.state == Download.STATE_QUEUED -> stringResource(R.string.downloads_queued)
    else -> stringResource(R.string.downloads_progress, d.percent.toInt())
}
