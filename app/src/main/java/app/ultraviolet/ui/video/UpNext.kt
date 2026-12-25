package app.ultraviolet.ui.video

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.ultraviolet.R
import app.ultraviolet.ui.catchup.ClipRow

/** Under a clip that is one of several: all of them, the one that plays marked; a tap plays another. */
@Composable
fun UpNext(queue: ClipQueueState, onPick: (Int) -> Unit, modifier: Modifier = Modifier) {
    // The clip that plays on top, what comes after it below.
    val list = rememberLazyListState(initialFirstVisibleItemIndex = queue.index)
    LaunchedEffect(queue.index) { list.animateScrollToItem(queue.index) }
    Column(modifier) {
        HorizontalDivider()
        Text(
            stringResource(R.string.catch_up_position, queue.index + 1, queue.clips.size),
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
        )
        LazyColumn(state = list) {
            itemsIndexed(queue.clips, key = { _, c -> c.route.id }) { i, c ->
                ClipRow(c.route.title, c.thumbnailUrl, c.seconds, c.route.channelName, seen = false, current = i == queue.index, onClick = { if (i != queue.index) onPick(i) })
            }
        }
    }
}
