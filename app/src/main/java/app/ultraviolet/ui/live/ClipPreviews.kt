package app.ultraviolet.ui.live

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.ultraviolet.R
import app.ultraviolet.background.screenScope
import app.ultraviolet.chat.ClipCard
import app.ultraviolet.chat.ClipCards
import app.ultraviolet.twitch.chat.ChatMessage
import app.ultraviolet.twitch.gql.ClipInfo
import app.ultraviolet.twitch.gql.ClipLinks
import app.ultraviolet.ui.common.clock
import app.ultraviolet.ui.common.compactCount
import coil3.compose.AsyncImage
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import javax.inject.Inject
import kotlin.math.roundToInt

@HiltViewModel
class ClipPreviewsViewModel @Inject constructor(val cards: ClipCards) : ViewModel(screenScope()) {
    val enabled: StateFlow<Boolean> = cards.enabled.stateIn(viewModelScope, SharingStarted.Eagerly, false)
}

/**
 * The slot under chat messages (ChatDecor.messageExtra) that shows clip cards, or null while Settings › Chat › Clip
 * previews is off (then nothing is looked up).
 */
@Composable
fun rememberClipPreviewSlot(vm: ClipPreviewsViewModel = hiltViewModel()): (@Composable (ChatMessage) -> Unit)? {
    val enabled by vm.enabled.collectAsStateWithLifecycle()
    return remember(enabled, vm) { if (enabled) { m -> ClipPreviews(m, vm.cards) } else null }
}

@Composable
private fun ClipPreviews(m: ChatMessage, cards: ClipCards) {
    val slugs = remember(m.id, m.text) { ClipLinks.slugs(m.text) }
    if (slugs.isEmpty()) return
    val all by cards.cards.collectAsStateWithLifecycle()
    slugs.forEach { slug ->
        LaunchedEffect(slug) { cards.request(slug) }
        (all[slug] as? ClipCard.Found)?.let { ClipPreviewCard(it.info) }
    }
}

@Composable
private fun ClipPreviewCard(clip: ClipInfo) {
    val links = androidx.compose.ui.platform.LocalUriHandler.current
    val open = stringResource(R.string.live_extras_clip_open, clip.title)
    Row(
        Modifier.padding(start = 4.dp, top = 4.dp, bottom = 2.dp).widthIn(max = 420.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .clickable { links.openUri(ClipLinks.url(clip.slug)) }
            .semantics { contentDescription = open },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box {
            AsyncImage(
                clip.thumbnailUrl.ifBlank { null }, null,
                Modifier.size(width = 112.dp, height = 63.dp).background(MaterialTheme.colorScheme.surfaceVariant),
                contentScale = ContentScale.Crop,
            )
            if (clip.durationSeconds > 0) {
                Text(
                    clock(clip.durationSeconds.roundToInt().coerceAtLeast(1).toLong()),
                    color = Color.White,
                    style = MaterialTheme.typography.labelSmall,
                    modifier = Modifier.align(Alignment.BottomEnd).padding(3.dp)
                        .background(Color.Black.copy(alpha = 0.7f), RoundedCornerShape(3.dp)).padding(horizontal = 3.dp),
                )
            }
        }
        Column(Modifier.padding(horizontal = 8.dp, vertical = 4.dp)) {
            Text(clip.title.ifBlank { clip.slug }, style = MaterialTheme.typography.labelLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
            val by = listOfNotNull(
                clip.broadcaster.ifBlank { null },
                clip.creator.ifBlank { null }?.let { stringResource(R.string.live_extras_clip_by, it) },
                clip.views.takeIf { it > 0 }?.let { stringResource(R.string.live_extras_clip_views, compactCount(it)) },
            ).joinToString("  ·  ")
            if (by.isNotEmpty()) {
                Text(by, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}
