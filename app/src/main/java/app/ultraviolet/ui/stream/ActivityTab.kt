package app.ultraviolet.ui.stream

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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CardGiftcard
import androidx.compose.material.icons.filled.Diamond
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.HowToVote
import androidx.compose.material.icons.filled.LiveTv
import androidx.compose.material.icons.filled.Paid
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.Tv
import androidx.compose.material.icons.filled.TvOff
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.ultraviolet.R
import app.ultraviolet.twitch.stream.StreamEvent
import app.ultraviolet.ui.common.clock

/**
 * What happened on the channel since the stream manager was opened (EventSub keeps no history, and Twitch has no
 * API for past follows/subs in one feed), newest first.
 */
@Composable
internal fun ActivityTab(vm: StreamManagerViewModel) {
    val entries = vm.activity.collected()
    val missing = vm.missingEvents.collected()

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (missing.isNotEmpty()) {
            item {
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)) {
                    Column(Modifier.padding(16.dp)) {
                        Text(stringResource(R.string.activity_missing, missing.sorted().joinToString(", ")))
                    }
                }
            }
        }
        if (entries.isEmpty()) item { Hint(stringResource(R.string.activity_empty)) }
        items(entries, key = { it.id }) { entry -> ActivityRow(entry.event) }
    }
}

@Composable
private fun ActivityRow(event: StreamEvent) {
    val (icon, text) = describe(event)
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Icon(icon, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.primary)
        Text(text, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        Text(
            localTime(event.at),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** "1000" -> "Tier 1"; Prime subs come as tier 1000 too. */
@Composable
private fun tier(tier: String): String = stringResource(R.string.activity_tier, (tier.toIntOrNull() ?: 1000) / 1000)

@Composable
private fun describe(e: StreamEvent): Pair<ImageVector, String> = when (e) {
    is StreamEvent.Followed -> Icons.Default.Favorite to stringResource(R.string.activity_follow, e.user.name)
    is StreamEvent.Subscribed -> Icons.Default.Star to
        if (e.isGift) stringResource(R.string.activity_sub_gifted, e.user.name, tier(e.tier))
        else stringResource(R.string.activity_sub, e.user.name, tier(e.tier))
    is StreamEvent.Resubscribed -> Icons.Default.Star to
        stringResource(R.string.activity_resub, e.user.name, e.cumulativeMonths, tier(e.tier)) +
        (if (e.message.isNotBlank()) ": “${e.message}”" else "")
    is StreamEvent.GiftedSubs -> Icons.Default.CardGiftcard to pluralStringResource(
        R.plurals.activity_gift, e.total, e.gifter?.name ?: stringResource(R.string.activity_anonymous), e.total, tier(e.tier),
    )
    is StreamEvent.Cheered -> Icons.Default.Diamond to pluralStringResource(
        R.plurals.activity_cheer, e.bits, e.user?.name ?: stringResource(R.string.activity_anonymous), e.bits,
    ) + (if (e.message.isNotBlank()) ": “${e.message}”" else "")
    is StreamEvent.RaidReceived -> Icons.Default.Groups to
        pluralStringResource(R.plurals.activity_raid_in, e.viewers, e.from.name, e.viewers)
    is StreamEvent.RaidSent -> Icons.Default.Groups to
        pluralStringResource(R.plurals.activity_raid_out, e.viewers, e.to.name, e.viewers)
    is StreamEvent.RedemptionAdded -> Icons.Default.Paid to
        (if (e.kind == null) stringResource(R.string.activity_redemption, e.redemption.userName, e.redemption.reward.title)
        else e.redemption.userName + ": " + app.ultraviolet.ui.channel.redemptionText(e.kind, e.redemption.reward.title, e.emote)) +
        (if (e.redemption.userInput.isNotBlank()) ": “${e.redemption.userInput}”" else "")
    is StreamEvent.AdBreakBegan -> Icons.Default.Tv to stringResource(
        if (e.isAutomatic) R.string.activity_ad_auto else R.string.activity_ad_manual,
        clock(e.durationSeconds.toLong()),
    )
    is StreamEvent.PollUpdate -> Icons.Default.HowToVote to when (e.phase) {
        StreamEvent.Phase.BEGIN -> stringResource(R.string.activity_poll_begin, e.poll.title)
        else -> {
            val winner = e.poll.choices.maxByOrNull { it.votes }
            stringResource(R.string.activity_poll_end, e.poll.title, winner?.title.orEmpty())
        }
    }
    is StreamEvent.PredictionUpdate -> Icons.Default.HowToVote to when (e.phase) {
        StreamEvent.Phase.BEGIN -> stringResource(R.string.activity_prediction_begin, e.prediction.title)
        StreamEvent.Phase.LOCK -> stringResource(R.string.activity_prediction_lock, e.prediction.title)
        else -> if (e.prediction.status == "RESOLVED") {
            val winner = e.prediction.outcomes.firstOrNull { it.id == e.prediction.winningOutcomeId }
            stringResource(R.string.activity_prediction_resolved, e.prediction.title, winner?.title.orEmpty())
        } else {
            stringResource(R.string.activity_prediction_canceled, e.prediction.title)
        }
    }
    is StreamEvent.StreamOnline -> Icons.Default.LiveTv to stringResource(R.string.activity_online)
    is StreamEvent.StreamOffline -> Icons.Default.TvOff to stringResource(R.string.activity_offline)
}
