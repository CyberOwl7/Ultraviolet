package app.ultraviolet.ui.continuewatching

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.ultraviolet.R
import app.ultraviolet.playback.ContinueWatching
import app.ultraviolet.ui.common.rememberCrossfadeImage
import app.ultraviolet.ui.nav.LocalAppActions
import coil3.compose.AsyncImage
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject

@HiltViewModel
class ContinueWatchingViewModel @Inject constructor(private val store: ContinueWatching) : ViewModel() {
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
        Text(stringResource(R.string.continue_watching), style = MaterialTheme.typography.titleSmall)
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(end = 8.dp)) {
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
            AsyncImage(
                rememberCrossfadeImage(e.route.avatarUrl.ifBlank { null }), null,
                Modifier.padding(top = 2.dp).size(32.dp).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceVariant),
            )
            Column(Modifier.weight(1f).padding(start = 8.dp)) {
                Text(
                    e.route.title.ifBlank { stringResource(R.string.continue_watching_untitled) },
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    listOfNotNull(e.route.channelName.ifBlank { null }, left(e)).joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Box(Modifier.size(36.dp), contentAlignment = Alignment.Center) {
                IconButton(onClick = onRemove) {
                    Icon(Icons.Default.Close, stringResource(R.string.continue_watching_remove), Modifier.size(18.dp))
                }
            }
        }
        LinearProgressIndicator(
            progress = { e.progress },
            modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
            drawStopIndicator = {},
        )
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
