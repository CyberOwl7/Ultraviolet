package app.ultraviolet.ui.catchup

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesomeMotion
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.DoneAll
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.ultraviolet.R
import app.ultraviolet.clips.CatchUpChannel
import app.ultraviolet.ui.common.Avatar
import app.ultraviolet.ui.common.BackTopBar
import app.ultraviolet.ui.common.EmptyState
import app.ultraviolet.ui.common.ErrorNote
import app.ultraviolet.ui.common.LabelBadge
import app.ultraviolet.ui.common.clock
import app.ultraviolet.ui.common.compactCount
import app.ultraviolet.ui.common.relativeTime
import app.ultraviolet.ui.common.rememberCrossfadeImage
import app.ultraviolet.ui.home.midSentence
import app.ultraviolet.ui.nav.LocalAppActions
import coil3.compose.AsyncImage
import kotlin.math.roundToInt

/** What the user missed: the best clips of their channels since they last watched each, to play one after another. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CatchUpScreen(onBack: () -> Unit, vm: CatchUpViewModel = hiltViewModel()) {
    val state by vm.state.collectAsStateWithLifecycle()
    val seen by vm.seen.collectAsStateWithLifecycle()
    val actions = LocalAppActions.current
    val play = { clip: String? -> vm.play(clip)?.let(actions.openVideo); Unit }
    Scaffold(
        topBar = {
            BackTopBar(stringResource(R.string.catch_up), onBack) {
                if (state.channels.isNotEmpty()) {
                    IconButton(onClick = vm::caughtUp) { Icon(Icons.Default.DoneAll, stringResource(R.string.catch_up_done)) }
                }
            }
        },
    ) { inner ->
        PullToRefreshBox(
            isRefreshing = state.loading && state.channels.isEmpty(),
            onRefresh = vm::refresh,
            modifier = Modifier.padding(top = inner.calculateTopPadding()).fillMaxSize(),
        ) {
            val side = LocalLayoutDirection.current
            LazyColumn(
                Modifier.fillMaxSize(),
                contentPadding = PaddingValues(
                    start = inner.calculateStartPadding(side), end = inner.calculateEndPadding(side),
                    bottom = inner.calculateBottomPadding() + 16.dp,
                ),
            ) {
                state.error?.let { item("error") { ErrorNote(it, vm::refresh, Modifier.padding(16.dp)) } }
                if (state.channels.isNotEmpty()) {
                    item("play") { PlayAll(state, onPlay = { play(null) }) }
                } else if (!state.loading && state.error == null) {
                    item("empty") { Nothing(state, onUndo = vm::undoCaughtUp) }
                }
                state.channels.forEach { (channel, clips) ->
                    item("channel:${channel.id}") { ChannelTitle(channel, onOpen = { actions.openProfile(channel.login) }) }
                    items(clips, key = { it.id }) { c ->
                        ClipRow(
                            title = c.title, thumbnailUrl = c.thumbnailUrl, seconds = c.duration.roundToInt(),
                            line = listOf(stringResource(R.string.video_views, compactCount(c.viewCount)), relativeTime(c.createdAt)).filter { it.isNotBlank() }.joinToString(" · "),
                            seen = c.id in seen, current = false, onClick = { play(c.id) },
                        )
                    }
                }
                if (state.loading && state.channels.isNotEmpty()) {
                    item("loading") { Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp) } }
                } else if (!state.loading) {
                    if (state.incomplete) {
                        item("incomplete") {
                            Text(
                                stringResource(R.string.catch_up_incomplete),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                            )
                        }
                    }
                    if (state.left > 0 && state.error == null) {
                        item("more") {
                            Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) {
                                OutlinedButton(onClick = vm::more) { Text(pluralStringResource(R.plurals.catch_up_more, state.left, state.left)) }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PlayAll(state: CatchUpState, onPlay: () -> Unit) {
    val clips = state.clips
    val minutes = (clips.sumOf { it.duration } / 60).roundToInt().coerceAtLeast(1)
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(
            pluralStringResource(R.plurals.catch_up_summary, clips.size, clips.size, minutes),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f).padding(end = 12.dp),
        )
        Button(onClick = onPlay) {
            Icon(Icons.Default.PlayArrow, null, Modifier.padding(end = 6.dp).size(20.dp))
            Text(stringResource(R.string.catch_up_play))
        }
    }
}

/** No clips: caught up, or just nothing new. */
@Composable
private fun Nothing(state: CatchUpState, onUndo: () -> Unit) = EmptyState(
    Icons.Default.AutoAwesomeMotion,
    stringResource(R.string.catch_up_empty_title),
    stringResource(if (state.undo != null) R.string.catch_up_done_text else R.string.catch_up_empty_text),
) {
    if (state.undo != null) OutlinedButton(onClick = onUndo) { Text(stringResource(R.string.catch_up_undo)) }
}

@Composable
private fun ChannelTitle(channel: CatchUpChannel, onOpen: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onOpen).padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Avatar(channel.avatarUrl, 36.dp)
        Column(Modifier.weight(1f).padding(start = 12.dp)) {
            Text(channel.name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.semantics { heading() })
            val since = midSentence(relativeTime(channel.since))
            Text(
                stringResource(if (channel.watched) R.string.catch_up_since_watched else R.string.catch_up_since, since),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** A clip in a list: [seen] ones step back, the one that plays ([current]) stands out. */
@Composable
internal fun ClipRow(title: String, thumbnailUrl: String, seconds: Int, line: String, seen: Boolean, current: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth()
            .background(if (current) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent)
            .clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 6.dp).alpha(if (seen && !current) 0.55f else 1f),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.width(120.dp).aspectRatio(16f / 9f).clip(MaterialTheme.shapes.small).background(MaterialTheme.colorScheme.surfaceContainerHigh)) {
            AsyncImage(rememberCrossfadeImage(thumbnailUrl.ifBlank { null }), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            LabelBadge(clock(seconds.toLong()), Color.Black.copy(alpha = 0.7f), Modifier.align(Alignment.BottomEnd).padding(4.dp))
        }
        Column(Modifier.weight(1f).padding(start = 12.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (line.isNotEmpty()) Text(line, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (seen) Icon(Icons.Default.CheckCircle, stringResource(R.string.catch_up_seen), Modifier.padding(start = 8.dp).size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
