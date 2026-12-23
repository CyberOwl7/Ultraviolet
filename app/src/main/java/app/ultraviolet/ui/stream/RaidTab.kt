package app.ultraviolet.ui.stream

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.ultraviolet.R
import app.ultraviolet.ui.common.ConfirmDialog
import app.ultraviolet.ui.common.compactCount
import coil3.compose.AsyncImage

/** Raid a live channel you follow, or one found by name. Starting a raid asks first; it can be cancelled. */
@Composable
internal fun RaidTab(vm: StreamManagerViewModel) {
    val state = vm.raid.collected()
    val live = vm.overview.collected().stream != null
    var confirm by remember { mutableStateOf<RaidTarget?>(null) }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        state.pending?.let { target ->
            item {
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(stringResource(R.string.raid_pending, target.name), fontWeight = FontWeight.Bold)
                        Text(stringResource(R.string.raid_pending_hint))
                        Button(onClick = vm::cancelRaid, enabled = !state.busy) { Text(stringResource(R.string.raid_cancel)) }
                    }
                }
            }
        }
        if (!live) item { Hint(stringResource(R.string.raid_offline_hint)) }
        item {
            OutlinedTextField(
                value = state.query,
                onValueChange = vm::searchRaid,
                label = { Text(stringResource(R.string.raid_search)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        if (state.query.isNotBlank()) {
            items(state.results, key = { "s-" + it.id }) { r ->
                RaidRow(r.thumbnailUrl, r.displayName, r.gameName, r.title, viewers = null) {
                    confirm = RaidTarget(r.id, r.login, r.displayName)
                }
            }
        } else {
            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        stringResource(R.string.raid_followed_live),
                        Modifier.weight(1f),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                    )
                    TextButton(onClick = { vm.loadFollowedLive() }) { Text(stringResource(R.string.refresh)) }
                }
            }
            val followed = state.followed
            when {
                followed == null -> item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
                followed.isEmpty() -> item { Hint(stringResource(R.string.raid_nobody_live)) }
                else -> items(followed, key = { "f-" + it.id }) { s ->
                    RaidRow(s.thumbnail(160, 90), s.userName, s.gameName, s.title, viewers = s.viewerCount) {
                        confirm = RaidTarget(s.userId, s.userLogin, s.userName)
                    }
                }
            }
        }
    }

    confirm?.let { target ->
        ConfirmDialog(
            stringResource(R.string.raid_confirm_title, target.name),
            stringResource(R.string.raid_confirm_text, target.name),
            stringResource(R.string.raid_start),
            onConfirm = { vm.startRaid(target) },
            onDismiss = { confirm = null },
        )
    }
}

@Composable
private fun RaidRow(image: String, name: String, game: String, title: String, viewers: Int?, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        AsyncImage(
            image,
            null,
            Modifier.size(96.dp, 54.dp).clip(RoundedCornerShape(6.dp)),
            contentScale = ContentScale.Crop,
        )
        Column(Modifier.weight(1f)) {
            Row {
                Text(name, Modifier.weight(1f), fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                viewers?.let { Text(compactCount(it), style = MaterialTheme.typography.bodySmall) }
            }
            if (game.isNotBlank()) Text(game, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary, maxLines = 1)
            Text(title, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}
