package app.ultraviolet.ui.downloads

import android.text.format.Formatter
import android.widget.Toast
import androidx.annotation.OptIn
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.DownloadDone
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.util.UnstableApi
import app.ultraviolet.R
import app.ultraviolet.downloads.VideoDownloads
import app.ultraviolet.ui.common.AppMenuItem
import app.ultraviolet.ui.nav.LocalAppActions
import app.ultraviolet.ui.video.VideoPlayerViewModel
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.delay
import javax.inject.Inject

@HiltViewModel
class DownloadsViewModel @Inject constructor(val downloads: VideoDownloads) : ViewModel()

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
        AppMenuItem(
            text = { Text(stringResource(R.string.downloads_delete)) },
            leadingIcon = { Icon(Icons.Default.Delete, null) },
            onClick = { close(); vm.removeDownload() },
        )
    }
}

/** The home screen menu's Downloads entry; [onOpen] shows the list. */
@Composable
fun DownloadsMenuItem(close: () -> Unit, onOpen: () -> Unit) {
    AppMenuItem(
        text = { Text(stringResource(R.string.downloads_title)) },
        leadingIcon = { Icon(Icons.Default.DownloadDone, null) },
        onClick = { close(); onOpen() },
    )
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
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
                Row(Modifier.fillMaxWidth().padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
                    val total = items.sumOf { it.bytes }
                    Column(Modifier.weight(1f).padding(start = 12.dp)) {
                        Text(stringResource(R.string.downloads_title), style = MaterialTheme.typography.titleLarge)
                        if (total > 0) {
                            Text(
                                stringResource(R.string.downloads_total, Formatter.formatShortFileSize(context, total)),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    IconButton(onClick = onDismiss) { Icon(Icons.Default.Close, stringResource(R.string.downloads_close)) }
                }
                if (items.isEmpty()) {
                    Text(
                        stringResource(R.string.downloads_empty),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(16.dp),
                    )
                }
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
                                    LinearProgressIndicator(progress = { d.percent / 100f }, modifier = Modifier.fillMaxWidth().padding(top = 4.dp))
                                }
                            }
                            IconButton(onClick = { vm.downloads.remove(d.route.id) }) {
                                Icon(Icons.Default.Delete, stringResource(R.string.downloads_delete))
                            }
                        }
                        HorizontalDivider()
                    }
                }
            }
        }
    }
}

@OptIn(UnstableApi::class)
@Composable
private fun stateText(d: VideoDownloads.Item): String = when {
    d.done -> stringResource(R.string.downloads_done)
    d.failed -> stringResource(R.string.downloads_failed)
    d.state == androidx.media3.exoplayer.offline.Download.STATE_QUEUED -> stringResource(R.string.downloads_queued)
    else -> stringResource(R.string.downloads_progress, d.percent.toInt())
}
