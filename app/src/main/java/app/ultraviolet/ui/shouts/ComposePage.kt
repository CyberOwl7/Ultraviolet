package app.ultraviolet.ui.shouts

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.ultraviolet.R
import app.ultraviolet.shouts.Shouts
import app.ultraviolet.twitch.gql.GqlShouts
import app.ultraviolet.twitch.gql.ShoutGroup
import app.ultraviolet.twitch.helix.Clip
import app.ultraviolet.ui.common.ConfirmDialog
import app.ultraviolet.ui.common.ErrorNote
import app.ultraviolet.ui.common.Loading
import app.ultraviolet.ui.common.SectionTitle
import coil3.compose.AsyncImage

/** Writing a Shout: who gets it, the text, a clip; sent after a confirmation, as it can't be taken back unread. */
@Composable
internal fun ColumnScope.ComposePage(shouts: Shouts) {
    BackHandler { shouts.open(Shouts.Page.Sent) }
    val groups by shouts.groups.collectAsStateWithLifecycle()
    val draft by shouts.draft.collectAsStateWithLifecycle()
    val clips by shouts.clips.collectAsStateWithLifecycle()
    val sending by shouts.sending.collectAsStateWithLifecycle()
    var confirming by remember { mutableStateOf(false) }
    // Only groups the app has a name for: a streamer should know who a Shout goes to.
    val known = groups.shouts.filter { groupTexts(it.type) != null }
    val group = known.firstOrNull { it.type == draft.group && it.canSend }
    val clipMissing = group?.needsClip == true && draft.clip == null && clips?.isEmpty() != true

    Column(
        Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        SectionTitle(stringResource(R.string.shouts_who))
        when {
            groups.failed -> ErrorNote(stringResource(R.string.shouts_groups_failed), onRetry = shouts::refreshGroups)
            !groups.loaded -> Loading()
            known.isEmpty() -> Quiet(stringResource(R.string.shouts_none_waiting))
            else -> Column(Modifier.selectableGroup()) {
                known.sortedByDescending { it.canSend }.forEach { g ->
                    GroupRow(g, selected = g == group, enabled = g.canSend && !sending) { shouts.edit(draft.copy(group = g.type)) }
                }
            }
        }
        SectionTitle(stringResource(R.string.shouts_message))
        OutlinedTextField(
            draft.text, { shouts.edit(draft.copy(text = it)) },
            enabled = !sending,
            placeholder = { Text(stringResource(R.string.shouts_message_hint)) },
            supportingText = { Text("${draft.text.length}/${GqlShouts.MAX_LENGTH}") },
            minLines = 3,
            modifier = Modifier.fillMaxWidth(),
        )
        SectionTitle(
            stringResource(R.string.shouts_clip),
            subtitle = stringResource(
                when {
                    clips?.isEmpty() == true -> R.string.shouts_no_clips
                    group?.needsClip == true -> R.string.shouts_clip_needed
                    else -> R.string.shouts_clip_optional
                },
            ),
        )
        val list = clips
        if (list == null) Loading()
        else LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            items(list, key = { it.id }) { c ->
                val chosen = c.id == draft.clip?.id
                ClipCard(c, chosen) { if (!sending) shouts.edit(draft.copy(clip = if (chosen) null else c)) }
            }
        }
        if (group != null) Quiet(stringResource(if (group.public) R.string.shouts_visibility_public else R.string.shouts_visibility_private))
    }
    ShoutsNotice(shouts)
    Button(
        onClick = { confirming = true },
        enabled = group != null && draft.text.isNotBlank() && !clipMissing && !sending,
        modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 12.dp),
    ) { Text(stringResource(R.string.shouts_send)) }

    if (confirming && group != null) {
        ConfirmDialog(
            stringResource(R.string.shouts_send_title),
            stringResource(R.string.shouts_send_to, groupName(group.type).orEmpty(), pluralStringResource(R.plurals.shouts_viewers, group.viewers, group.viewers)) +
                " " + stringResource(if (group.public) R.string.shouts_visibility_public else R.string.shouts_visibility_private),
            stringResource(R.string.shouts_send),
            onConfirm = shouts::send,
            onDismiss = { confirming = false },
        )
    }
}

@Composable
private fun Quiet(text: String) = Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)

@Composable
private fun GroupRow(g: ShoutGroup, selected: Boolean, enabled: Boolean, onSelect: () -> Unit) {
    val texts = groupTexts(g.type) ?: return
    Row(
        Modifier.fillMaxWidth().clip(MaterialTheme.shapes.medium)
            .selectable(selected, enabled = enabled, role = Role.RadioButton, onClick = onSelect)
            .alpha(if (g.canSend) 1f else 0.6f).padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected, onClick = null, enabled = enabled, modifier = Modifier.padding(horizontal = 12.dp))
        Column(Modifier.weight(1f)) {
            Text(stringResource(texts.first), style = MaterialTheme.typography.titleSmall)
            Text(
                stringResource(if (g.canSend) texts.second else R.string.shouts_group_wait),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Text(
            pluralStringResource(R.plurals.shouts_viewers, g.viewers, g.viewers),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 8.dp),
        )
    }
}

@Composable
private fun ClipCard(clip: Clip, chosen: Boolean, onClick: () -> Unit) {
    Card(
        onClick = onClick,
        border = if (chosen) BorderStroke(2.dp, MaterialTheme.colorScheme.primary) else null,
        modifier = Modifier.width(160.dp).semantics { selected = chosen },
    ) {
        AsyncImage(clip.thumbnailUrl, null, Modifier.fillMaxWidth().height(90.dp), contentScale = ContentScale.Crop)
        Text(
            clip.title,
            style = MaterialTheme.typography.bodySmall,
            minLines = 2,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(8.dp),
        )
    }
}
