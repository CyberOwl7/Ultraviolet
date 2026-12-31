package app.ultraviolet.ui.continuewatching

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.ultraviolet.R
import app.ultraviolet.background.screenScope
import app.ultraviolet.playback.ContinueWatching
import app.ultraviolet.ui.common.Avatar
import app.ultraviolet.ui.common.EdgeRow
import app.ultraviolet.ui.common.ProgressBar
import app.ultraviolet.ui.common.SectionTitle
import app.ultraviolet.ui.nav.LocalAppActions
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject

@HiltViewModel
class ContinueWatchingViewModel @Inject constructor(private val store: ContinueWatching) : ViewModel(screenScope()) {
    val entries = store.entries
    fun remove(id: String) = store.remove(id)
}

/**
 * On top of the start screen's Live list: past broadcasts and videos started and not finished, newest first, each
 * with how far along it is. A tap resumes where it was left; ✕ takes it off the row. Nothing when there are none.
 */
@Composable
fun ContinueWatchingRow(vm: ContinueWatchingViewModel, modifier: Modifier = Modifier) {
    val entries by vm.entries.collectAsStateWithLifecycle()
    if (entries.isEmpty()) return
    val openVideo = LocalAppActions.current.openVideo
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        SectionTitle(stringResource(R.string.continue_watching))
        EdgeRow {
            items(entries, key = { it.route.id }) { e ->
                EntryCard(e, onOpen = { openVideo(e.route) }, onRemove = { vm.remove(e.route.id) })
            }
        }
    }
}

@Composable
private fun EntryCard(e: ContinueWatching.Entry, onOpen: () -> Unit, onRemove: () -> Unit) {
    Card(
        onClick = onOpen,
        modifier = Modifier.width(220.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
    ) {
        Row(Modifier.padding(start = 10.dp, top = 8.dp), verticalAlignment = Alignment.Top) {
            Avatar(e.route.avatarUrl, 32.dp, Modifier.padding(top = 2.dp))
            Column(Modifier.weight(1f).padding(start = 8.dp)) {
                Text(
                    e.route.title.ifBlank { stringResource(R.string.continue_watching_untitled) },
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                // The channel's name gives way to the time left, not the other way round.
                Row {
                    val style = MaterialTheme.typography.bodySmall
                    val color = MaterialTheme.colorScheme.onSurfaceVariant
                    val left = left(e)
                    Text(e.route.channelName, style = style, color = color, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                    if (left != null) Text(if (e.route.channelName.isBlank()) left else " · $left", style = style, color = color, maxLines = 1)
                }
            }
            Box(Modifier.size(36.dp), contentAlignment = Alignment.Center) {
                IconButton(onClick = onRemove) {
                    Icon(Icons.Default.Close, stringResource(R.string.continue_watching_remove), Modifier.size(18.dp))
                }
            }
        }
        ProgressBar({ e.progress }, Modifier.padding(top = 8.dp))
    }
}

/** "1h 20m left"; null when the length isn't known. */
@Composable
private fun left(e: ContinueWatching.Entry): String? {
    if (e.durationMs <= 0) return null
    val minutes = ((e.durationMs - e.positionMs).coerceAtLeast(0) / 60_000).toInt()
    return if (minutes >= 60) stringResource(R.string.continue_watching_left_hours, minutes / 60, minutes % 60)
    else stringResource(R.string.continue_watching_left_minutes, minutes.coerceAtLeast(1))
}
