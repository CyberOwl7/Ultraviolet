package app.ultraviolet.ui.live

import androidx.annotation.StringRes
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Diamond
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.Train
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.ultraviolet.R
import app.ultraviolet.twitch.events.ApproachingTrain
import app.ultraviolet.twitch.events.TrainDetails
import app.ultraviolet.twitch.events.TrainKind
import app.ultraviolet.twitch.live.HypeTrain
import app.ultraviolet.ui.chat.BannerFrame
import app.ultraviolet.ui.common.Avatar
import app.ultraviolet.ui.common.Motion
import app.ultraviolet.ui.common.ProgressBar
import app.ultraviolet.ui.common.clock
import app.ultraviolet.ui.common.compactCount
import app.ultraviolet.ui.common.rememberNow
import app.ultraviolet.ui.events.RewardRow
import app.ultraviolet.ui.events.readable
import app.ultraviolet.ui.nav.LocalAppActions
import app.ultraviolet.ui.theme.Flame

/** The running (or just ended) hype train: its kind, level and time, what is special about it. A tap shows all of it. */
@Composable
internal fun HypeTrainBanner(train: HypeTrain, onDismiss: () -> Unit) {
    var open by rememberSaveable(train.id) { mutableStateOf(false) }
    val label = stringResource(R.string.train_details)
    BannerFrame(onDismiss) {
        Column(Modifier.fillMaxWidth().then(if (train.details != null) Modifier.clickable(onClickLabel = label) { open = true } else Modifier)) {
            TrainHead(train, trainColor(train.details))
            if (!train.ended) {
                train.details?.let { highlight(it) }?.let {
                    Text(it, style = MaterialTheme.typography.labelMedium, color = trainColor(train.details), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
    if (open) TrainSheet(train, onDismiss = { open = false })
}

/** Title, time and progress. */
@Composable
private fun TrainHead(train: HypeTrain, color: Color) {
    val d = train.details
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Default.Train, null, Modifier.size(16.dp), tint = color)
        Text(
            stringResource(if (train.ended) R.string.live_hype_ended else titleOf(d), train.level),
            style = MaterialTheme.typography.labelLarge, modifier = Modifier.weight(1f).padding(start = 4.dp), maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
        // Who drives it, as pictures; their names are in the window.
        if (!train.ended) d?.conductors?.forEach { c -> Avatar(c.pictureUrl, 18.dp, Modifier.padding(start = 4.dp)) }
        if (!train.ended) {
            train.expiresAtMillis?.let {
                Text(clock((it - rememberNow()) / 1000), style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(start = 8.dp))
            }
        }
    }
    if (!train.ended && train.goal > 0) {
        val gifts = d?.giftWorth?.takeIf { it > 0 }?.let { (((train.goal - train.progress).coerceAtLeast(0) + it - 1) / it).toInt() }
        Text(
            if (gifts != null) pluralStringResource(R.plurals.train_gifts_left, gifts, compactCount(gifts), train.level + 1)
            else stringResource(R.string.live_hype_progress, compactCount(train.progress), compactCount(train.goal)),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        val done by animateFloatAsState((train.progress.toFloat() / train.goal).coerceIn(0f, 1f), Motion.move(), label = "hype")
        ProgressBar({ done }, color = color)
    }
}

/** A train that needs a few more people to start. */
@Composable
internal fun ApproachingBanner(train: ApproachingTrain, onDismiss: () -> Unit) {
    BannerFrame(onDismiss) {
        Column {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.Train, null, Modifier.size(16.dp), tint = Flame)
                Text(
                    stringResource(soonOf(train.kind)), style = MaterialTheme.typography.labelLarge,
                    modifier = Modifier.weight(1f).padding(start = 4.dp), maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                train.expiresAtMillis?.let { Text(clock((it - rememberNow()) / 1000), style = MaterialTheme.typography.labelMedium) }
            }
            train.eventsLeft?.takeIf { it > 0 }?.let {
                Text(pluralStringResource(R.plurals.train_soon_left, it, it), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@StringRes
private fun titleOf(d: TrainDetails?): Int = when (d?.kind) {
    TrainKind.GoldenKappa -> R.string.train_kappa
    TrainKind.Treasure -> R.string.train_treasure
    TrainKind.Mythic -> R.string.train_mythic
    TrainKind.Community -> R.string.train_community
    TrainKind.Chest -> R.string.train_chest
    TrainKind.Regular, null -> if (d?.sharedWith.isNullOrEmpty()) R.string.live_hype_level else R.string.train_shared
}

@StringRes
private fun soonOf(kind: TrainKind): Int = when (kind) {
    TrainKind.GoldenKappa -> R.string.train_soon_kappa
    TrainKind.Treasure -> R.string.train_soon_treasure
    TrainKind.Mythic -> R.string.train_soon_mythic
    TrainKind.Community -> R.string.train_soon_community
    TrainKind.Chest -> R.string.train_soon_chest
    TrainKind.Regular -> R.string.train_soon
}

/** The streamer's colour for the train where it can be seen, else the app's; gold for the golden one. */
@Composable
private fun trainColor(d: TrainDetails?): Color = when {
    d?.kind == TrainKind.GoldenKappa || d?.kind == TrainKind.Treasure -> GOLD.readable()
    d?.color != null -> app.ultraviolet.ui.common.parseHexColor(d.color!!)?.readable() ?: Flame
    else -> Flame
}

private val GOLD = Color(0xFFFFC83D)

/** The one line that matters most about it. */
@Composable
private fun highlight(d: TrainDetails): String? = when {
    d.discount?.mark == TrainDetails.Mark.Reached -> stringResource(R.string.train_discount_now, d.discount!!.percent)
    d.discount != null -> stringResource(R.string.train_discount, d.discount!!.percent, d.discount!!.level)
    d.record == TrainDetails.Mark.Reached -> stringResource(R.string.train_record)
    d.community != null -> communityText(d.community!!)
    d.record == TrainDetails.Mark.Near -> stringResource(R.string.train_record_near)
    d.sharedWith.isNotEmpty() -> stringResource(R.string.train_with, d.sharedWith.joinToString(", "))
    d.fast -> stringResource(R.string.train_fast)
    else -> null
}

@Composable
private fun communityText(c: TrainDetails.Community): String =
    if (c.reached && c.emotes > 0) pluralStringResource(R.plurals.train_community_now, c.emotes, c.emotes)
    else stringResource(R.string.train_community_from, c.level)

/** Everything about the train. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TrainSheet(train: HypeTrain, onDismiss: () -> Unit) {
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) { TrainSheetContent(train, onDismiss) }
}

@Composable
internal fun TrainSheetContent(train: HypeTrain, onDismiss: () -> Unit) {
    val d = train.details ?: TrainDetails()
    val openProfile = LocalAppActions.current.openProfile
    Column(
        Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 16.dp).navigationBarsPadding(),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        TrainHead(train, trainColor(train.details))
        listOfNotNull(
            when (d.kind) {
                TrainKind.GoldenKappa -> stringResource(R.string.train_kappa_note)
                TrainKind.Mythic -> stringResource(R.string.train_mythic_note)
                TrainKind.Chest -> stringResource(R.string.train_chest_note)
                else -> null
            },
            d.discount?.let { if (it.mark == TrainDetails.Mark.Reached) stringResource(R.string.train_discount_now, it.percent) else stringResource(R.string.train_discount, it.percent, it.level) },
            d.community?.let { communityText(it) },
            d.sharedWith.takeIf { it.isNotEmpty() }?.let { stringResource(R.string.train_with, it.joinToString(", ")) },
            stringResource(R.string.train_fast).takeIf { d.fast },
            when (d.record) {
                TrainDetails.Mark.Reached -> stringResource(R.string.train_record)
                TrainDetails.Mark.Near -> stringResource(R.string.train_record_near)
                TrainDetails.Mark.No -> d.bestLevel?.let { stringResource(R.string.train_best, it) }
            },
            train.total.takeIf { it > 0 }?.let { stringResource(R.string.train_total, compactCount(it)) },
        ).forEach { Text(it, style = MaterialTheme.typography.bodyMedium) }
        if (d.conductors.isNotEmpty()) {
            Title(stringResource(R.string.train_conductors))
            d.conductors.forEach { c ->
                Row(
                    Modifier.fillMaxWidth().clickable { onDismiss(); openProfile(c.login) }.padding(vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Avatar(c.pictureUrl, 32.dp)
                    Column(Modifier.weight(1f)) {
                        Text(c.name, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(
                            stringResource(if (c.bits) R.string.train_conductor_bits else R.string.train_conductor_subs),
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Icon(if (c.bits) Icons.Default.Diamond else Icons.Default.Star, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (c.amount > 0) Text(compactCount(c.amount), style = MaterialTheme.typography.titleSmall)
                }
            }
        }
        val prizes = listOfNotNull(d.prize) + d.rewards
        if (prizes.isNotEmpty()) {
            Title(stringResource(R.string.train_rewards))
            RewardRow(prizes)
        }
    }
}

@Composable
private fun Title(text: String) =
    Text(text, style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 10.dp).semantics { heading() })
