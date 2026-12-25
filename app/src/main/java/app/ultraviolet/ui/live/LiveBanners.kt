package app.ultraviolet.ui.live

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.filled.Train
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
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
import app.ultraviolet.ui.channel.readableNameColor
import app.ultraviolet.ui.chat.BannerFrame
import app.ultraviolet.ui.chat.PollBanner
import app.ultraviolet.ui.chat.PredictionBanner
import app.ultraviolet.ui.common.Leaving
import app.ultraviolet.ui.common.Motion
import app.ultraviolet.ui.common.ProgressBar
import app.ultraviolet.ui.common.clock
import app.ultraviolet.ui.common.compactCount
import app.ultraviolet.ui.common.rememberNow
import app.ultraviolet.ui.part.PartChannel
import app.ultraviolet.ui.part.PollPart
import app.ultraviolet.ui.part.PredictionPart
import app.ultraviolet.ui.part.TakePartViewModel
import app.ultraviolet.ui.theme.Flame
import app.ultraviolet.ui.theme.isDark

/** The viewer's live banners over the chat (inside ChatBanners): pinned message, hype train, prediction, poll. */
@Composable
fun LiveEventBanners(vm: LiveBannersViewModel = hiltViewModel(), channel: PartChannel? = null, onSpent: () -> Unit = {}) {
    val banners by vm.banners.collectAsStateWithLifecycle()
    LiveBannerList(banners, vm::dismiss, channel, onSpent)
}

/**
 * [banners] drawn one under the other (also the multi-view chat's, per channel). With the [channel] they belong to, the
 * viewer can predict and vote in them (ui/part); [onSpent] after points went.
 */
@Composable
fun LiveBannerList(banners: List<LiveBanner>, onDismiss: (String) -> Unit, channel: PartChannel? = null, onSpent: () -> Unit = {}) {
    val part = if (channel != null) hiltViewModel<TakePartViewModel>() else null
    // At most one of each, always in this order (LiveBannerState); one that goes fades out where it was.
    Leaving(banners.firstNotNullOfOrNull { it as? LiveBanner.PinBanner }) { b -> PinBanner(b.pin, onDismiss = { onDismiss(b.key) }) }
    Leaving(banners.firstNotNullOfOrNull { it as? LiveBanner.HypeTrainBanner }) { b -> HypeTrainBanner(b.train, onDismiss = { onDismiss(b.key) }) }
    Leaving(banners.firstNotNullOfOrNull { it as? LiveBanner.PredictionBanner }) { b ->
        if (channel != null && part != null) PredictionPart(b.prediction, channel, part, onSpent) { onDismiss(b.key) }
        else PredictionBanner(b.prediction, onDismiss = { onDismiss(b.key) })
    }
    Leaving(banners.firstNotNullOfOrNull { it as? LiveBanner.PollBanner }) { b ->
        if (channel != null && part != null) PollPart(b.poll, channel, part, onSpent) { onDismiss(b.key) }
        else PollBanner(b.poll, onDismiss = { onDismiss(b.key) })
    }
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
            val nameColor = readableNameColor(pin.senderColor, pin.senderId, dark = MaterialTheme.colorScheme.isDark)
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
                Icon(Icons.Default.Train, null, Modifier.size(16.dp), tint = Flame)
                val title = if (train.ended) {
                    stringResource(R.string.live_hype_ended, train.level)
                } else {
                    stringResource(R.string.live_hype_level, train.level)
                }
                Text(title, style = MaterialTheme.typography.labelLarge, modifier = Modifier.weight(1f).padding(start = 4.dp), maxLines = 1)
                if (!train.ended) {
                    train.expiresAtMillis?.let { Text(clock((it - rememberNow()) / 1000), style = MaterialTheme.typography.labelMedium) }
                }
            }
            if (!train.ended && train.goal > 0) {
                Text(
                    stringResource(R.string.live_hype_progress, compactCount(train.progress.toInt()), compactCount(train.goal.toInt())),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                val done by animateFloatAsState((train.progress.toFloat() / train.goal).coerceIn(0f, 1f), Motion.move(), label = "hype")
                ProgressBar({ done }, color = Flame)
            }
        }
    }
}

