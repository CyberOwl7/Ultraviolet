package app.ultraviolet.ui.live

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.filled.Train
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.ultraviolet.R
import app.ultraviolet.twitch.live.HypeTrain
import app.ultraviolet.twitch.live.PinnedChat
import app.ultraviolet.ui.chat.BannerFrame
import app.ultraviolet.ui.chat.PollBanner
import app.ultraviolet.ui.chat.PredictionBanner
import app.ultraviolet.ui.common.Leaving
import app.ultraviolet.ui.common.Motion
import app.ultraviolet.ui.common.clock
import app.ultraviolet.ui.common.compactCount
import app.ultraviolet.ui.common.parseHexColor
import kotlinx.coroutines.delay

/** The viewer's live banners over the chat (inside ChatBanners): pinned message, hype train, prediction, poll. */
@Composable
fun LiveEventBanners(vm: LiveBannersViewModel = hiltViewModel()) {
    val banners by vm.banners.collectAsStateWithLifecycle()
    LiveBannerList(banners, vm::dismiss)
}

/** [banners] drawn one under the other (also the multi-view chat's, per channel). */
@Composable
fun LiveBannerList(banners: List<LiveBanner>, onDismiss: (String) -> Unit) {
    // At most one of each, always in this order (LiveBannerState); one that goes fades out where it was.
    Leaving(banners.firstNotNullOfOrNull { it as? LiveBanner.PinBanner }) { b -> PinBanner(b.pin, onDismiss = { onDismiss(b.key) }) }
    Leaving(banners.firstNotNullOfOrNull { it as? LiveBanner.HypeTrainBanner }) { b -> HypeTrainBanner(b.train, onDismiss = { onDismiss(b.key) }) }
    Leaving(banners.firstNotNullOfOrNull { it as? LiveBanner.PredictionBanner }) { b ->
        PredictionBanner(b.prediction, onDismiss = { onDismiss(b.key) })
    }
    Leaving(banners.firstNotNullOfOrNull { it as? LiveBanner.PollBanner }) { b -> PollBanner(b.poll, onDismiss = { onDismiss(b.key) }) }
}

@Composable
private fun PinBanner(pin: PinnedChat, onDismiss: () -> Unit) {
    // Two lines, the whole message on a tap (the banners scroll if that gets tall, see ChannelScreen's ChatStack).
    var expanded by remember(pin.text) { mutableStateOf(false) }
    BannerFrame(onDismiss) {
        Column(Modifier.fillMaxWidth().clickable { expanded = !expanded }) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.PushPin, null, Modifier.size(14.dp), tint = MaterialTheme.colorScheme.primary)
                Text(
                    if (pin.pinnedBy.isNotBlank()) stringResource(R.string.live_pinned_by, pin.pinnedBy) else stringResource(R.string.live_pinned),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(start = 4.dp),
                )
            }
            val nameColor = parseHexColor(pin.senderColor) ?: MaterialTheme.colorScheme.onSurface
            Text(
                buildAnnotatedString {
                    withStyle(SpanStyle(color = nameColor, fontWeight = FontWeight.Bold)) { append(pin.senderName) }
                    append(": ")
                    append(pin.text)
                },
                style = MaterialTheme.typography.bodySmall,
                maxLines = if (expanded) Int.MAX_VALUE else 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun HypeTrainBanner(train: HypeTrain, onDismiss: () -> Unit) {
    BannerFrame(onDismiss) {
        Column {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.Train, null, Modifier.size(16.dp), tint = HYPE_COLOR)
                val title = if (train.ended) {
                    stringResource(R.string.live_hype_ended, train.level)
                } else {
                    stringResource(R.string.live_hype_level, train.level)
                }
                Text(title, style = MaterialTheme.typography.labelLarge, modifier = Modifier.weight(1f).padding(start = 4.dp), maxLines = 1)
                if (!train.ended) {
                    val left = rememberSecondsLeft(train.expiresAtMillis)
                    if (left != null) Text(clock(left.toLong()), style = MaterialTheme.typography.labelMedium)
                }
            }
            if (!train.ended && train.goal > 0) {
                Text(
                    stringResource(R.string.live_hype_progress, compactCount(train.progress.toInt()), compactCount(train.goal.toInt())),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                val done by animateFloatAsState((train.progress.toFloat() / train.goal).coerceIn(0f, 1f), Motion.move(), label = "hype")
                LinearProgressIndicator(
                    progress = { done },
                    color = HYPE_COLOR,
                    modifier = Modifier.fillMaxWidth().height(3.dp),
                )
            }
        }
    }
}

/** Seconds until [atMillis], ticking once a second; null when unknown. */
@Composable
private fun rememberSecondsLeft(atMillis: Long?): Int? {
    val left by produceState<Int?>(null, atMillis) {
        while (atMillis != null) {
            value = ((atMillis - System.currentTimeMillis()) / 1000).toInt().coerceAtLeast(0)
            delay(1_000)
        }
    }
    return left
}

private val HYPE_COLOR = Color(0xFFFF7A3D)
