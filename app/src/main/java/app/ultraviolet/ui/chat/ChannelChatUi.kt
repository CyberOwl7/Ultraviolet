package app.ultraviolet.ui.chat

import android.content.ClipData
import android.widget.Toast
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Diamond
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.LocalFireDepartment
import androidx.compose.material.icons.outlined.LocalFireDepartment
import androidx.compose.material.icons.filled.Headphones
import androidx.compose.material.icons.outlined.Headphones
import androidx.compose.material.icons.filled.Stars
import androidx.compose.material.icons.filled.SyncProblem
import androidx.compose.material3.AssistChip
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.ultraviolet.twitch.publicapi.RedeemResult
import app.ultraviolet.R
import app.ultraviolet.ui.common.Avatar
import app.ultraviolet.ui.theme.Flame
import app.ultraviolet.ui.theme.TwitchPurple
import app.ultraviolet.websession.WebSessionPurpose
import app.ultraviolet.channels.twitchChannelUrl
import app.ultraviolet.twitch.helix.Poll
import app.ultraviolet.twitch.helix.Prediction
import app.ultraviolet.ui.channel.ChannelViewModel
import app.ultraviolet.ui.channel.ChatDecor
import app.ultraviolet.ui.channel.ChatInserts
import app.ultraviolet.ui.channel.ChatLine
import app.ultraviolet.ui.channel.ChatStatus
import app.ultraviolet.ui.common.Browser
import app.ultraviolet.ui.common.Leaving
import app.ultraviolet.ui.common.Motion
import app.ultraviolet.ui.common.compactCount
import app.ultraviolet.ui.settings.LurkSetup
import app.ultraviolet.ui.settings.rememberLurkSetup
import coil3.compose.AsyncImage
import kotlinx.coroutines.launch

// The channel screen's chat extras. ChannelScreen only places these; the state is in ChannelChatViewModel.

/** Display settings, other channels, reward names and tap actions for ChatList. */
@Composable
fun rememberChatDecor(chatVm: ChannelChatViewModel, vm: ChannelViewModel): ChatDecor {
    val prefs by chatVm.prefs.collectAsStateWithLifecycle()
    val channels by chatVm.channels.collectAsStateWithLifecycle()
    val badges by chatVm.channelBadges.collectAsStateWithLifecycle()
    val ownRewards by chatVm.rewardLabels.collectAsStateWithLifecycle()
    val powerUpPrices by chatVm.powerUpPrices.collectAsStateWithLifecycle()
    val sharedChat = chatVm.shared.collectAsStateWithLifecycle().value != null
    // Reward names seen in redemptions (Hermes) fill in for viewers without the twitch.tv web login.
    val liveRewards by androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel<app.ultraviolet.ui.live.LiveBannersViewModel>().rewardLabels.collectAsStateWithLifecycle()
    // The website's list wins (current names and costs); a cost seen in a redemption fills a gap.
    val rewards = remember(ownRewards, liveRewards) {
        liveRewards + ownRewards.mapValues { (id, own) -> if (own.cost == null) own.copy(cost = liveRewards[id]?.cost) else own }
    }
    val clipCards = app.ultraviolet.ui.live.rememberClipPreviewSlot() // Settings › Chat › Clip previews
    return remember(prefs, channels, badges, rewards, powerUpPrices, sharedChat, chatVm, vm, clipCards) {
        ChatDecor(
            prefs = prefs,
            channelBadges = badges,
            channels = channels,
            rewards = rewards,
            powerUpPrices = powerUpPrices,
            sharedChat = sharedChat,
            onUser = chatVm::openCard,
            onBadge = chatVm::showBadge,
            onDismiss = vm::dismissLine,
            onUnknownChannel = chatVm::channelSeen,
            onMention = { m -> vm.inserts.insert("@${m.login} ") },
            messageExtra = clipCards,
        )
    }
}

/** For ChatInput: puts mentions into the chat box as they come. */
@Composable
fun ChatInsertsEffect(inserts: ChatInserts, onInsert: (String) -> Unit) {
    LaunchedEffect(inserts) { inserts.texts.collect(onInsert) }
}

/** Picking the channel for watch streaks or auto-lurk; the first pick asks for what lurking needs ([LurkSetup]). */
private class ChannelPicks(private val chatVm: ChannelChatViewModel, private val setup: LurkSetup) {
    fun reminder(on: Boolean) {
        // Not picked where the channel has no watch streaks (setStreakReminder says so).
        if (chatVm.setStreakReminder(on) && on) setup.added()
    }

    fun lurkList(on: Boolean) {
        chatVm.setLurkListed(on)
        if (on) setup.added()
    }
}

@Composable
private fun rememberChannelPicks(chatVm: ChannelChatViewModel): ChannelPicks {
    val setup = rememberLurkSetup()
    return remember(chatVm, setup) { ChannelPicks(chatVm, setup) }
}

/**
 * The streak chip over the video (landscape with chat hidden, where the bar under the player isn't shown): the same
 * chip, ring and "kept" moment; tap for the streak sheet.
 */
@Composable
fun VideoStreakChip(chatVm: ChannelChatViewModel) {
    val picks = rememberChannelPicks(chatVm)
    val points by chatVm.points.collectAsStateWithLifecycle()
    val shareable by chatVm.shareableStreak.collectAsStateWithLifecycle()
    var details by rememberSaveable { mutableStateOf(false) }
    val status = points.status ?: return
    LiveStreakChip(status, points.playingSinceMillis, shareable != null, onClick = { details = true })
    if (details) {
        StreakSheet(
            points,
            onReminder = picks::reminder,
            onLurkList = picks::lurkList,
            onShare = null,
            onDismiss = { details = false },
        )
    }
}

/** Above the chat: connection state, Shared Chat, polls/predictions, channel points and streak. */
@Composable
fun ChatBanners(chatVm: ChannelChatViewModel, vm: ChannelViewModel, modifier: Modifier = Modifier) {
    val picks = rememberChannelPicks(chatVm)
    val status by vm.chatStatus.collectAsStateWithLifecycle()
    val shared by chatVm.shared.collectAsStateWithLifecycle()
    val banners by chatVm.banners.collectAsStateWithLifecycle()
    val points by chatVm.points.collectAsStateWithLifecycle()
    val shareable by chatVm.shareableStreak.collectAsStateWithLifecycle()
    var sharing by rememberSaveable { mutableStateOf(false) }
    var streakDetails by rememberSaveable { mutableStateOf(false) }
    Column(modifier.fillMaxWidth()) {
        ConnectionPill(status)
        Leaving(shared) { SharedChatBanner(it, onDismiss = { chatVm.dismiss(it.key) }) }
        // At most one of each (Twitch runs one poll and one prediction at a time).
        Leaving(banners.firstNotNullOfOrNull { it as? ChatBanner.PollBanner }) { b -> PollBanner(b.poll, onDismiss = { chatVm.dismiss(b.key) }) }
        Leaving(banners.firstNotNullOfOrNull { it as? ChatBanner.PredictionBanner }) { b ->
            PredictionBanner(b.prediction, onDismiss = { chatVm.dismiss(b.key) })
        }
        app.ultraviolet.ui.live.LiveEventBanners()
        PointsRow(
            // Claiming presses Twitch's button on its page in the background; the page only opens if that fails.
            points, onReminder = picks::reminder, onLurkList = picks::lurkList, onClaimOnPage = rememberClaimOnPage(vm)?.let { page -> { chatVm.claimNow(page) } },
            onRewards = if (points.canRedeem) chatVm::openRewards else null,
            // The balance comes from the twitch.tv login, which Bits and the checkout pages need too.
            onBits = if (points.balance != null) chatVm::openBits else null,
            onShareStreak = shareable?.let { { sharing = true } },
            onStreakDetails = { streakDetails = true },
        )
    }
    if (streakDetails) {
        StreakSheet(
            points,
            onReminder = picks::reminder,
            onLurkList = picks::lurkList,
            onShare = shareable?.let {
                {
                    streakDetails = false
                    sharing = true
                }
            },
            onDismiss = { streakDetails = false },
        )
    }
    shareable?.takeIf { sharing }?.let { streak ->
        ShareStreakDialog(
            count = streak.count,
            onDismiss = { sharing = false },
            onShared = chatVm::streakShared,
            share = chatVm::shareStreak,
            sendToChat = { vm.send(it) },
        )
    }
}

@Composable
private fun ConnectionPill(status: ChatStatus) {
    val text = when (status) {
        is ChatStatus.Reconnecting -> stringResource(R.string.chat_reconnecting)
        is ChatStatus.Reconnected -> if (status.filled > 0) {
            pluralStringResource(R.plurals.chat_reconnected_filled, status.filled, status.filled)
        } else {
            stringResource(R.string.chat_reconnected)
        }
        else -> null
    }
    val reconnecting = status is ChatStatus.Reconnecting
    Leaving(text?.let { it to reconnecting }) { (shown, waiting) ->
        Row(
            Modifier.fillMaxWidth()
                .background(if (waiting) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.secondaryContainer)
                .padding(horizontal = 12.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val color = if (waiting) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onSecondaryContainer
            if (waiting) Icon(Icons.Default.SyncProblem, null, Modifier.padding(end = 6.dp).size(16.dp), tint = color)
            Text(shown, style = MaterialTheme.typography.labelMedium, color = color)
        }
    }
}

@Composable
internal fun BannerFrame(onDismiss: () -> Unit, content: @Composable () -> Unit) {
    Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh, modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.padding(start = 12.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f)) { content() }
            IconButton(onClick = onDismiss, modifier = Modifier.size(36.dp)) {
                Icon(Icons.Default.Close, stringResource(R.string.chat_dismiss), Modifier.size(18.dp))
            }
        }
    }
}

@Composable
private fun SharedChatBanner(shared: SharedChatUi, onDismiss: () -> Unit) {
    BannerFrame(onDismiss) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                stringResource(if (shared.confirmed) R.string.shared_chat_title else R.string.shared_chat_seen),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary,
            )
            Spacer(Modifier.width(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                shared.channels.take(6).forEach { c ->
                    Avatar(c.avatarUrl, 20.dp)
                }
                Text(
                    shared.channels.joinToString(", ") { it.name },
                    style = MaterialTheme.typography.labelMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
internal fun PollBanner(poll: Poll, onDismiss: () -> Unit) {
    BannerFrame(onDismiss) {
        Column {
            Text(
                stringResource(if (poll.isActive) R.string.banner_poll else R.string.live_poll_ended, poll.title),
                style = MaterialTheme.typography.labelLarge,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            val total = poll.totalVotes.coerceAtLeast(1)
            // Once it's over, the choice(s) with the most votes are marked.
            val top = if (poll.isActive || poll.totalVotes == 0) -1 else poll.choices.maxOf { it.votes }
            poll.choices.forEach { c ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        if (c.votes == top) "✓ " + c.title else c.title,
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = if (c.votes == top) FontWeight.Bold else null,
                        modifier = Modifier.weight(1f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text("${c.votes * 100 / total}% · ${compactCount(c.votes)}", style = MaterialTheme.typography.labelSmall)
                }
                val share by animateFloatAsState(c.votes / total.toFloat(), Motion.move(), label = "votes")
                LinearProgressIndicator(progress = { share }, modifier = Modifier.fillMaxWidth().height(3.dp))
            }
        }
    }
}

@Composable
internal fun PredictionBanner(p: Prediction, onDismiss: () -> Unit) {
    BannerFrame(onDismiss) {
        Column {
            Text(
                stringResource(
                    when (p.status) {
                        "LOCKED", "RESOLVE_PENDING", "CANCEL_PENDING" -> R.string.banner_prediction_locked
                        "RESOLVED" -> R.string.live_prediction_resolved
                        "CANCELED" -> R.string.live_prediction_canceled
                        else -> R.string.banner_prediction
                    },
                    p.title,
                ),
                style = MaterialTheme.typography.labelLarge,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            val total = p.outcomes.sumOf { it.channelPoints }.coerceAtLeast(1)
            p.outcomes.forEach { o ->
                val color = if (o.color.equals("PINK", ignoreCase = true)) Color(0xFFF5009B) else Color(0xFF387AFF)
                val won = p.status == "RESOLVED" && o.id == p.winningOutcomeId
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        if (won) "✓ " + o.title else o.title,
                        style = MaterialTheme.typography.bodySmall,
                        color = color,
                        fontWeight = if (won) FontWeight.Bold else null,
                        modifier = Modifier.weight(1f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text("${o.channelPoints * 100 / total}% · ${compactCount(o.users)}", style = MaterialTheme.typography.labelSmall)
                }
                val share by animateFloatAsState(o.channelPoints / total.toFloat(), Motion.move(), label = "points")
                LinearProgressIndicator(progress = { share }, color = color, modifier = Modifier.fillMaxWidth().height(3.dp))
            }
        }
    }
}

/** A channel list's button above the chat: filled and tinted while the channel is on it. */
@Composable
private fun ListToggle(
    on: Boolean,
    onIcon: ImageVector,
    offIcon: ImageVector,
    onTint: Color,
    label: String,
    onClick: () -> Unit,
) {
    IconButton(onClick = onClick, modifier = Modifier.size(36.dp)) {
        Icon(
            if (on) onIcon else offIcon,
            label,
            Modifier.size(18.dp),
            tint = if (on) onTint else MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PointsRow(
    points: PointsUi,
    onReminder: (Boolean) -> Unit,
    onLurkList: (Boolean) -> Unit,
    onClaimOnPage: (() -> Unit)? = null,
    onRewards: (() -> Unit)? = null,
    /** Opens the Bits & subs sheet (cheer, Get Bits, subscribe, gift subs). */
    onBits: (() -> Unit)? = null,
    /** Twitch offers to share the watch streak in chat: opens the share dialog. */
    onShareStreak: (() -> Unit)? = null,
    /** Opens the watch streak sheet (StreakSheet). */
    onStreakDetails: () -> Unit = {},
) {
    // The status chip when the status is known (as on Following); else the count, or "kept" (never where the
    // channel's settings say watch streaks are off).
    val streakShown = points.status != null ||
        points.streak?.let { it.count != null || (it.keptRecently() && !points.streaksOff) } == true
    if (points.balance == null && !streakShown && !points.streakReminder && !points.lurkListed && points.problem == null && !points.bonusReady && !points.streaksOff && onShareStreak == null) return
    // Two lines: balance, bonus, streak and the two list buttons (watch streak, auto-lurk); then any problem and its "Claim on Twitch's page"
    // (on one line they didn't fit a phone, and the button was squeezed into a letters-wide column).
    Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainer)) {
        Row(
            Modifier.fillMaxWidth().padding(start = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            points.balance?.let {
                // The balance opens the channel's rewards (RewardsSheet) when there are any to redeem.
                val rewardsLabel = stringResource(R.string.rewards_open)
                Row(
                    Modifier.heightIn(min = 36.dp)
                        .then(if (onRewards != null) Modifier.clip(RoundedCornerShape(8.dp)).clickable(onClickLabel = rewardsLabel, onClick = onRewards) else Modifier)
                        .padding(end = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.Default.Stars, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.tertiary)
                    Text(" " + stringResource(R.string.points_balance, compactCount(it)), style = MaterialTheme.typography.labelMedium)
                    if (onRewards != null) Icon(Icons.Default.ExpandMore, rewardsLabel, Modifier.size(16.dp))
                }
                Spacer(Modifier.width(4.dp))
            }
            if (onBits != null) {
                val bitsLabel = stringResource(R.string.bits_open)
                IconButton(onClick = onBits, modifier = Modifier.size(36.dp)) {
                    Icon(Icons.Default.Diamond, bitsLabel, Modifier.size(18.dp), tint = TwitchPurple)
                }
            }
            // A bonus chest waits (live points events or the last read); tap: claim it with Twitch's own button.
            if (points.bonusReady) app.ultraviolet.ui.live.BonusReadyChip(onClaimOnPage)
            // The streak: one chip with this stream's status (kept only once Twitch confirmed it for this stream;
            // at risk, not confirmed, missed, saving), tap for details. Without a status: the count or "kept".
            val status = points.status
            if (status != null) {
                Box(Modifier.weight(1f)) { LiveStreakChip(status, points.playingSinceMillis, onShareStreak != null, onClick = onStreakDetails) }
            } else points.streak?.let {
                val kept = it.keptRecently() && !points.streaksOff
                val count = it.count
                if (count != null || kept) {
                    Icon(Icons.Default.LocalFireDepartment, null, Modifier.size(16.dp), tint = Flame)
                    val text = when {
                        count == null -> stringResource(R.string.points_streak_kept)
                        kept -> stringResource(R.string.points_streak_count_kept, pluralStringResource(R.plurals.points_streak, count, count))
                        else -> pluralStringResource(R.plurals.points_streak, count, count)
                    }
                    // Takes the rest of the line (one line, "…" if need be), keeping the bell at the end.
                    Text(" $text", style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                }
            }
            if (!streakShown) Spacer(Modifier.weight(1f))
            // The watch streak list (reminders, lurk for the streak, missed streams saved) and the auto-lurk list.
            ListToggle(
                on = points.streakReminder,
                onIcon = Icons.Default.LocalFireDepartment,
                offIcon = Icons.Outlined.LocalFireDepartment,
                onTint = Flame,
                label = stringResource(if (points.streakReminder) R.string.streak_reminder_turn_off else R.string.streak_reminder_turn_on),
                onClick = { onReminder(!points.streakReminder) },
            )
            ListToggle(
                on = points.lurkListed,
                onIcon = Icons.Default.Headphones,
                offIcon = Icons.Outlined.Headphones,
                onTint = MaterialTheme.colorScheme.primary,
                label = stringResource(if (points.lurkListed) R.string.lurk_list_turn_off else R.string.lurk_list_turn_on),
                onClick = { onLurkList(!points.lurkListed) },
            )
        }
        if (points.streaksOff) {
            Text(
                stringResource(if (points.streakReminder) R.string.streak_off_marked else R.string.streak_off),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.outline,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(start = 12.dp, end = 12.dp, bottom = 4.dp),
            )
        }
        points.problem?.let {
            Text(
                stringResource(it),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.outline,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
            )
        }
        // Actions on a line of their own, from the left (the button's text lines up with the balance above); they
        // wrap rather than squeeze on a narrow panel (landscape).
        // Auto-claim refused: the user claims it with Twitch's own button (web-session branch).
        val claim = points.problem == R.string.points_integrity && onClaimOnPage != null && !points.bonusReady
        if (claim || onShareStreak != null) {
            FlowRow(Modifier.fillMaxWidth().padding(end = 4.dp), horizontalArrangement = Arrangement.Start) {
                if (claim && onClaimOnPage != null) {
                    TextButton(onClick = onClaimOnPage) {
                        Text(stringResource(R.string.websession_claim_on_page), style = MaterialTheme.typography.labelSmall, maxLines = 1, softWrap = false)
                    }
                }
                if (onShareStreak != null) {
                    TextButton(onClick = onShareStreak) {
                        Icon(Icons.Default.LocalFireDepartment, null, Modifier.size(14.dp), tint = Flame)
                        Text(" " + stringResource(R.string.streak_share_button), style = MaterialTheme.typography.labelSmall, maxLines = 1, softWrap = false)
                    }
                }
            }
        }
    }
}

/** The user card and badge sheet for everyone, and short confirmations. */
@Composable
fun ChannelChatDialogs(chatVm: ChannelChatViewModel, vm: ChannelViewModel, lines: List<ChatLine>) {
    val card by chatVm.card.collectAsStateWithLifecycle()
    val badge by chatVm.badge.collectAsStateWithLifecycle()
    val context = LocalContext.current
    LaunchedEffect(chatVm) { chatVm.toasts.collect { Toast.makeText(context, it, Toast.LENGTH_SHORT).show() } }
    card?.let { ViewerCardSheet(it, chatVm, vm, lines) }
    val rewards by chatVm.rewards.collectAsStateWithLifecycle()
    val onPage = rememberClaimOnPage(vm)
    val powerUpEmotes by chatVm.powerUpEmotes.collectAsStateWithLifecycle()
    // An emote unlocked with a power-up: the user's emotes again, so it is in the picker and works in messages.
    val unlocked = ((rewards?.state as? RedeemState.Done)?.result as? RedeemResult.Unlocked)?.emoteId
    LaunchedEffect(unlocked) { if (unlocked != null) vm.emotes.refreshTwitch() }
    val ownEmotes by vm.emotes.twitch.collectAsStateWithLifecycle()
    rewards?.let {
        RewardsSheet(
            it,
            onRedeem = chatVm::redeem,
            emotes = powerUpEmotes,
            onLoadEmotes = chatVm::loadPowerUpEmotes,
            onPowerUp = chatVm::redeemPowerUp,
            ownEmotes = ownEmotes,
            onGigantify = chatVm::gigantify,
            onPage = onPage,
            onQuickMax = { max -> chatVm.setQuickRedeemMax(max) },
            onQuick = { on -> chatVm.setQuickRedeem(on) },
            onFavorite = { reward, on -> chatVm.setFavoriteReward(reward.id, on) },
            onFavoritesOnly = { on -> chatVm.setFavoriteRewardsOnly(on) },
            onDismiss = chatVm::closeRewards,
        )
    }
    val bitsSheet by chatVm.bitsSheet.collectAsStateWithLifecycle()
    val openPage = rememberSignedInPageFor(vm)
    bitsSheet?.let {
        val state by vm.state.collectAsStateWithLifecycle()
        BitsSheet(
            it,
            channel = state.user?.displayName.orEmpty(),
            onCheer = chatVm::cheer,
            // The sheet closes for Twitch's page: opened again, it reads the Bits bought there.
            onPage = openPage?.let { open -> { purpose: WebSessionPurpose -> chatVm.closeBits(); open(purpose) } },
            onDismiss = chatVm::closeBits,
        )
    }
    badge?.let { BadgeSheet(it, chatVm) }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun BadgeSheet(badge: BadgeInfoUi, chatVm: ChannelChatViewModel) {
    ModalBottomSheet(onDismissRequest = chatVm::closeBadge) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            AsyncImage(badge.imageUrl, null, Modifier.size(56.dp))
            Text(badge.title, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 8.dp))
            if (badge.description.isNotBlank() && badge.description != badge.title) {
                Text(badge.description, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
            }
            Text(badge.setId, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline)
            TextButton(onClick = { chatVm.hideBadgeSet(badge.setId) }, modifier = Modifier.padding(vertical = 8.dp)) {
                Text(stringResource(R.string.badge_hide_kind))
            }
            Spacer(Modifier.height(16.dp))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun ViewerCardSheet(card: ViewerCardUi, chatVm: ChannelChatViewModel, vm: ChannelViewModel, lines: List<ChatLine>) {
    val context = LocalContext.current
    val m = card.message
    // Messages from this session that the phone log may not have yet (and recent-messages history).
    val inChat = remember(lines.size, m.userId) {
        lines.filterIsInstance<ChatLine.Message>().filter { it.message.userId == m.userId && it.message.channelId == m.channelId }
            .map { it.message to it.deleted }.reversed()
    }
    val history = remember(inChat, card.history) { (inChat + card.history).distinctBy { it.first.id } }
    // History lines are drawn like chat (emotes, badges): see CardHistory.kt.
    val decor = rememberChatDecor(chatVm, vm)
    val badges by vm.badges.collectAsStateWithLifecycle()
    ModalBottomSheet(onDismissRequest = chatVm::closeCard) {
        LazyColumn(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            item { ViewerCardHeader(card) }
            item { ViewerCardFacts(card) }
            item { ViewerCardActions(card, chatVm, vm, lines) }
            item { ViewerCardHistoryTitle(card, history.size) }
            items(history, key = { "h" + it.first.id }) { (msg, deleted) ->
                ViewerCardHistoryRow(msg) { CardHistoryText(msg, deleted, vm.emotes.rooms, badges, decor) }
            }
            item { Spacer(Modifier.height(24.dp)) }
        }
    }
}

/**
 * What anyone can do with a user from chat: mention, reply to their last message, copy the name, open their
 * channel, block / unblock (logged in), and report on twitch.tv (Twitch has no report API). Also in the moderator's
 * card.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ViewerCardActions(card: ViewerCardUi, chatVm: ChannelChatViewModel, vm: ChannelViewModel, lines: List<ChatLine>) {
    ViewerActions(card.message.userId, card.message.login, card.blocked, card.isMe, chatVm, vm, lines, onDone = chatVm::closeCard)
}

/** The same actions on a moderator's user card (ui/mod). */
@Composable
fun ModCardViewerActions(card: app.ultraviolet.ui.mod.UserCardState, chatVm: ChannelChatViewModel, vm: ChannelViewModel, onDone: () -> Unit) {
    // onDone closes the card, as on everyone's card: left open behind the channel page, its sheet came back up
    // during a back swipe from there and broke the swipe.
    ViewerActions(card.userId, card.login, chatVm.blockedState(card.userId), chatVm.isMe(card.userId), chatVm, vm, vm.lines, onDone = onDone)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ViewerActions(
    userId: String,
    login: String,
    blocked: Boolean?,
    isMe: Boolean,
    chatVm: ChannelChatViewModel,
    vm: ChannelViewModel,
    lines: List<ChatLine>,
    onDone: () -> Unit,
) {
    val context = LocalContext.current
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        app.ultraviolet.ui.live.GiftedSubsLine(lines, userId) // "Gifted N subs here", when chat said so
        if (!isMe && chatVm.loggedIn) {
            AssistChip(onClick = { vm.inserts.insert("@$login "); onDone() }, label = { Text(stringResource(R.string.chat_mention)) })
            // Derived, so a busy chat only recomposes this row when this user's last message changes.
            val last = remember(lines, userId) {
                derivedStateOf { lines.lastOrNull { it is ChatLine.Message && it.message.userId == userId && !it.deleted } as? ChatLine.Message }
            }.value
            if (last != null) {
                AssistChip(onClick = { vm.replyTo(last.message); onDone() }, label = { Text(stringResource(R.string.card_reply_last)) })
            }
            // A whisper to them (ui/whispers).
            app.ultraviolet.ui.whispers.WhisperChip(userId, login, onDone)
        }
        AssistChip(
            onClick = { scope.launch { clipboard.setClipEntry(ClipEntry(ClipData.newPlainText(login, login))) } },
            label = { Text(stringResource(R.string.chat_copy_name)) },
        )
        // The channel's page (its stream is one tap from there).
        val openProfile = app.ultraviolet.ui.nav.LocalAppActions.current.openProfile
        AssistChip(onClick = { openProfile(login); onDone() }, label = { Text(stringResource(R.string.card_open_channel)) })
        if (!isMe && chatVm.loggedIn && blocked != null) {
            AssistChip(
                onClick = { chatVm.setBlocked(userId, !blocked) },
                label = { Text(stringResource(if (blocked) R.string.card_unblock else R.string.card_block)) },
            )
        }
        if (!isMe) {
            AssistChip(
                onClick = { Browser.open(context, twitchChannelUrl(login)) },
                label = { Text(stringResource(R.string.card_report)) },
            )
        }
    }
}
