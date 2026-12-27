package app.ultraviolet.ui.chat

import app.ultraviolet.ui.common.Motion
import androidx.compose.animation.animateContentSize
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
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
import androidx.compose.material.icons.automirrored.filled.Reply
import androidx.compose.material.icons.filled.AccountBox
import androidx.compose.material.icons.filled.AlternateEmail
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.ultraviolet.twitch.publicapi.RedeemResult
import app.ultraviolet.twitch.publicapi.ViewerBet
import app.ultraviolet.R
import app.ultraviolet.ui.common.Avatar
import app.ultraviolet.ui.common.ChipRow
import app.ultraviolet.ui.common.VoteRow
import app.ultraviolet.ui.theme.Flame
import app.ultraviolet.ui.theme.PredictionBlue
import app.ultraviolet.ui.theme.PredictionPink
import app.ultraviolet.ui.theme.twitchPurpleText
import app.ultraviolet.ui.whispers.WhisperAction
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
import app.ultraviolet.ui.common.SwipeAway
import app.ultraviolet.ui.common.compactCount
import app.ultraviolet.ui.common.rememberCopy
import app.ultraviolet.ui.part.GoalsList
import app.ultraviolet.ui.part.PartChannel
import app.ultraviolet.ui.part.ResubPart
import app.ultraviolet.ui.part.TakePartViewModel
import app.ultraviolet.ui.part.rememberPartPage
import app.ultraviolet.ui.settings.LurkSetup
import app.ultraviolet.ui.settings.rememberLurkSetup
import coil3.compose.AsyncImage
import kotlinx.coroutines.delay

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
    val channel by vm.state.collectAsStateWithLifecycle()
    val language = channel.stream?.language
    return remember(prefs, channels, badges, rewards, powerUpPrices, sharedChat, chatVm, vm, clipCards, language) {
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
            // Guests can't write: no Mention or Reply in a message's menu.
            onMention = if (chatVm.loggedIn) ({ m -> vm.inserts.insert("@${m.login} ") }) else null,
            messageExtra = clipCards,
            onTextScale = chatVm::setTextScale,
            streamLanguage = language,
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
            chatVm.channelId,
            onReminder = picks::reminder,
            onLurkList = picks::lurkList,
            onShare = null,
            onDismiss = { details = false },
        )
    }
}

/** A column that grows and shrinks to what is in it, instead of pushing the chat in one jump. */
@Composable
internal fun GlidingColumn(content: @Composable () -> Unit) = Column(Modifier.fillMaxWidth().animateContentSize(Motion.move())) { content() }

/**
 * Above the chat: connection state, Shared Chat, polls/predictions, channel points and streak. [bars] goes around those
 * that tell what is on in the channel, so they can be folded away together. [focus]: only what is needed.
 */
@Composable
fun ChatBanners(chatVm: ChannelChatViewModel, vm: ChannelViewModel, modifier: Modifier = Modifier, focus: Boolean = false, bars: @Composable (@Composable () -> Unit) -> Unit = { it() }) {
    val picks = rememberChannelPicks(chatVm)
    val status by vm.chatStatus.collectAsStateWithLifecycle()
    val shared by chatVm.shared.collectAsStateWithLifecycle()
    val banners by chatVm.banners.collectAsStateWithLifecycle()
    val points by chatVm.points.collectAsStateWithLifecycle()
    val shareable by chatVm.shareableStreak.collectAsStateWithLifecycle()
    var sharing by rememberSaveable { mutableStateOf(false) }
    var streakDetails by rememberSaveable { mutableStateOf(false) }
    // Predicting, voting and sharing a resub, once the channel is looked up (ui/part).
    val partVm = hiltViewModel<TakePartViewModel>()
    val partChannel = rememberPartChannel(vm)
    val parts by partVm.parts.collectAsStateWithLifecycle()
    val hasGoals = parts[partChannel?.id]?.goals?.isNotEmpty() == true
    Column(modifier.fillMaxWidth()) {
        GlidingColumn {
            ConnectionPill(status)
            ChatWaitPill(vm.chatWait.collectAsStateWithLifecycle().value, onShowNow = vm::showChatNow)
        }
        bars {
            GlidingColumn {
                Leaving(shared) { SharedChatBanner(it, onDismiss = { chatVm.dismiss(it.key) }) }
                // What Twitch, the streamer or a sponsor runs here, and the channel's extensions (ui/events).
                app.ultraviolet.ui.events.EventStrip(vm.state.collectAsStateWithLifecycle().value.stream?.gameId)
                // At most one of each (Twitch runs one poll and one prediction at a time).
                Leaving(banners.firstNotNullOfOrNull { it as? ChatBanner.PollBanner }) { b -> PollBanner(b.poll, onDismiss = { chatVm.dismiss(b.key) }) }
                Leaving(banners.firstNotNullOfOrNull { it as? ChatBanner.PredictionBanner }) { b ->
                    PredictionBanner(b.prediction, onDismiss = { chatVm.dismiss(b.key) })
                }
                app.ultraviolet.ui.live.LiveEventBanners(channel = partChannel, onSpent = chatVm::pointsSpent)
            }
        }
        GlidingColumn {
            if (!focus) partChannel?.let { ResubPart(it, partVm) }
            PointsRow(
                // Claiming presses Twitch's button on its page in the background; the page only opens if that fails.
                points, chatVm.loggedIn, onReminder = picks::reminder, onLurkList = picks::lurkList, onClaimOnPage = rememberClaimOnPage(vm)?.let { page -> { chatVm.claimNow(page) } },
                onRewards = if (points.canRedeem || hasGoals) chatVm::openRewards else null,
                // The balance comes from the twitch.tv login, which Bits and the checkout pages need too.
                onBits = if (points.balance != null) chatVm::openBits else null,
                onShareStreak = shareable?.let { { sharing = true } },
                onStreakDetails = { streakDetails = true },
            )
        }
    }
    if (streakDetails) {
        StreakSheet(
            points,
            chatVm.channelId,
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

/** A banner over the chat: gone with its × or a swipe to either side. */
@Composable
internal fun BannerFrame(onDismiss: () -> Unit, content: @Composable () -> Unit) {
    SwipeAway(onDismiss) {
        Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh, modifier = Modifier.fillMaxWidth()) {
            Row(Modifier.padding(start = 12.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) { content() }
                IconButton(onClick = onDismiss, modifier = Modifier.size(36.dp)) {
                    Icon(Icons.Default.Close, stringResource(R.string.chat_dismiss), Modifier.size(18.dp))
                }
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
internal fun PollBanner(
    poll: Poll,
    onDismiss: () -> Unit,
    /** Choice ID -> the viewer's own votes, a line on taking part, and a tap on a choice (ui/part). */
    votes: Map<String, Int> = emptyMap(),
    note: String? = null,
    onPick: ((Poll.Choice) -> Unit)? = null,
) {
    BannerFrame(onDismiss) {
        Column {
            Text(
                stringResource(if (poll.isActive) R.string.banner_poll else R.string.live_poll_ended, poll.title),
                style = MaterialTheme.typography.labelLarge,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            // Once it's over, the choice(s) with the most votes are marked.
            val top = if (poll.isActive || poll.totalVotes == 0) -1 else poll.choices.maxOf { it.votes }
            poll.choices.forEach { c ->
                val mine = when (val n = votes[c.id] ?: 0) {
                    0 -> null
                    1 -> stringResource(R.string.part_my_vote)
                    else -> stringResource(R.string.part_my_votes, n)
                }
                Pickable(stringResource(R.string.part_pick_choice, c.title), onPick?.let { { it(c) } }) {
                    VoteRow(c.title, c.votes.toLong(), poll.totalVotes.toLong(), won = c.votes == top, style = MaterialTheme.typography.bodySmall) { percent ->
                        listOfNotNull(mine, "$percent%", compactCount(c.votes)).joinToString(" · ")
                    }
                }
            }
            note?.let { BannerNote(it) }
        }
    }
}

/** A banner's row that can be tapped ([label] says what for); as it is without [onClick]. */
@Composable
private fun Pickable(label: String, onClick: (() -> Unit)?, content: @Composable () -> Unit) {
    if (onClick == null) return content()
    Box(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(6.dp)).clickable(onClickLabel = label, onClick = onClick).padding(vertical = 7.dp),
    ) { content() }
}

@Composable
private fun BannerNote(text: String, color: Color = MaterialTheme.colorScheme.onSurfaceVariant) =
    Text(text, style = MaterialTheme.typography.labelSmall, color = color, modifier = Modifier.padding(vertical = 2.dp))

@Composable
internal fun PredictionBanner(
    p: Prediction,
    onDismiss: () -> Unit,
    /** The viewer's own points in it, a line on taking part, and a tap on an outcome (ui/part). */
    bet: ViewerBet? = null,
    note: String? = null,
    onPick: ((Prediction.Outcome) -> Unit)? = null,
) {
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
            val total = p.outcomes.sumOf { it.channelPoints }
            p.outcomes.forEach { o ->
                val mine = bet?.takeIf { it.outcomeId == o.id }?.let { stringResource(R.string.part_my_bet, compactCount(it.points)) }
                // Once the viewer's points are on one outcome, only that one takes more.
                val pick = onPick?.takeIf { bet == null || mine != null }
                Pickable(stringResource(R.string.part_pick_outcome, o.title), pick?.let { { it(o) } }) {
                    VoteRow(
                        o.title, o.channelPoints, total,
                        won = p.status == "RESOLVED" && o.id == p.winningOutcomeId,
                        color = if (o.color.equals("PINK", ignoreCase = true)) PredictionPink else PredictionBlue,
                        style = MaterialTheme.typography.bodySmall,
                    ) { percent -> listOfNotNull(mine, "$percent%", compactCount(o.users)).joinToString(" · ") }
                }
            }
            when (bet?.result) {
                "WIN" -> BannerNote(stringResource(R.string.part_bet_won, compactCount(bet.won ?: 0)), MaterialTheme.colorScheme.primary)
                "LOSE" -> BannerNote(stringResource(R.string.part_bet_lost, compactCount(bet.points)))
                "REFUND" -> BannerNote(stringResource(R.string.part_bet_refunded, compactCount(bet.points)))
                else -> note?.let { BannerNote(it) }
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
    /** With an account the row always shows, for its two list buttons; as a guest only when there is something in it. */
    loggedIn: Boolean,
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
    if (!loggedIn && points.balance == null && !streakShown && !points.streakReminder && !points.lurkListed && points.problem == null && !points.bonusReady && !points.streaksOff && onShareStreak == null) return
    // Two lines: balance, bonus, streak and the two list buttons (watch streak, auto-lurk); then any problem and its "Claim on Twitch's page"
    // (on one line they didn't fit a phone, and the button was squeezed into a letters-wide column).
    BoxWithConstraints(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainer)) {
    // A narrow panel (landscape) or big text: the bonus shows as an icon, so the streak keeps its place.
    val room = maxWidth / LocalDensity.current.fontScale.coerceAtLeast(1f)
    val tight = room < BONUS_NAME_MIN_WIDTH
    Column(Modifier.fillMaxWidth()) {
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
                    Text(" " + if (room < POINTS_NAME_MIN_WIDTH) compactCount(it) else stringResource(R.string.points_balance, compactCount(it)), style = MaterialTheme.typography.labelMedium)
                    if (onRewards != null) Icon(Icons.Default.ExpandMore, rewardsLabel, Modifier.size(16.dp))
                }
                Spacer(Modifier.width(4.dp))
            }
            if (onBits != null) {
                val bitsLabel = stringResource(R.string.bits_open)
                IconButton(onClick = onBits, modifier = Modifier.size(36.dp)) {
                    Icon(Icons.Default.Diamond, bitsLabel, Modifier.size(18.dp), tint = twitchPurpleText)
                }
            }
            // A bonus chest waits (live points events or the last read); tap: claim it with Twitch's own button.
            if (points.bonusReady) app.ultraviolet.ui.live.BonusReadyChip(onClaimOnPage, iconOnly = tight && streakShown)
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
                if (claim) {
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
}

/** Narrower than this (at the default text size), the points row shows the waiting bonus without its name. */
private val BONUS_NAME_MIN_WIDTH = 370.dp
/** Narrower than this, the balance is its star and number only. */
private val POINTS_NAME_MIN_WIDTH = 310.dp

private const val GOALS_REFRESH_MS = 20_000L

/** The channel on screen, once looked up, for taking part in what it runs. */
@Composable
private fun rememberPartChannel(vm: ChannelViewModel): PartChannel? {
    val state by vm.state.collectAsStateWithLifecycle()
    val user = state.user
    return remember(user?.id, user?.login) { user?.let { PartChannel(it.id, it.login) } }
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
    val openPage = rememberSignedInPageFor(vm)
    val powerUpEmotes by chatVm.powerUpEmotes.collectAsStateWithLifecycle()
    // An emote unlocked with a power-up: the user's emotes again, so it is in the picker and works in messages.
    val unlocked = ((rewards?.state as? RedeemState.Done)?.result as? RedeemResult.Unlocked)?.emoteId
    LaunchedEffect(unlocked) { if (unlocked != null) vm.emotes.refreshTwitch() }
    val ownEmotes by vm.emotes.twitch.collectAsStateWithLifecycle()
    val partVm = hiltViewModel<TakePartViewModel>()
    val partChannel = rememberPartChannel(vm)
    val parts by partVm.parts.collectAsStateWithLifecycle()
    // Community goals move with everybody's points: read again while the sheet is open, as the rewards are.
    val watched = partChannel?.id.takeIf { rewards != null }
    LaunchedEffect(watched) {
        while (watched != null) {
            partVm.refresh(watched)
            delay(GOALS_REFRESH_MS)
        }
    }
    rewards?.let {
        val goals = parts[partChannel?.id]?.goals.orEmpty()
        RewardsSheet(
            it,
            onRedeem = chatVm::redeem,
            emotes = powerUpEmotes,
            onLoadEmotes = chatVm::loadPowerUpEmotes,
            onPowerUp = chatVm::redeemPowerUp,
            ownEmotes = ownEmotes,
            onGigantify = chatVm::gigantify,
            onPage = openPage?.let { open -> { open(WebSessionPurpose.Points) } },
            onQuickMax = { max -> chatVm.setQuickRedeemMax(max) },
            onQuick = { on -> chatVm.setQuickRedeem(on) },
            onFavorite = { reward, on -> chatVm.setFavoriteReward(reward.id, on) },
            onFavoritesOnly = { on -> chatVm.setFavoriteRewardsOnly(on) },
            onDismiss = chatVm::closeRewards,
            goals = if (partChannel != null && goals.isNotEmpty()) {
                {
                    GoalsList(
                        goals, it.balance,
                        onGive = { goal, amount, id ->
                            partVm.give(partChannel.id, goal, amount, id).also { r -> if (r.wentThrough) chatVm.pointsSpent() }
                        },
                        onPage = rememberPartPage(partChannel),
                    )
                }
            } else null,
        )
    }
    val bitsSheet by chatVm.bitsSheet.collectAsStateWithLifecycle()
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
    val stream = vm.state.collectAsStateWithLifecycle().value.stream
    val hasBalance = chatVm.points.collectAsStateWithLifecycle().value.balance != null
    app.ultraviolet.ui.events.EventsWindows(
        game = stream?.gameName, live = stream != null,
        onPage = openPage.takeIf { chatVm.loggedIn },
        onBits = chatVm::openBits.takeIf { hasBalance },
    )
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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ViewerCardSheet(card: ViewerCardUi, chatVm: ChannelChatViewModel, vm: ChannelViewModel, lines: List<ChatLine>) {
    val m = card.message
    val history = rememberCardHistory(card, lines)
    // History lines are drawn like chat (emotes, badges): see CardHistory.kt.
    val decor = rememberChatDecor(chatVm, vm)
    val badges by vm.badges.collectAsStateWithLifecycle()
    ModalBottomSheet(onDismissRequest = chatVm::closeCard) {
        LazyColumn(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            item { ViewerCardHeader(card) }
            item { ViewerCardFacts(card) }
            item { ViewerActions(m.userId, m.login, card.blocked, card.isMe, chatVm, vm, lines, onDone = chatVm::closeCard) }
            item { ViewerCardHistoryTitle(card, history.size) }
            items(history, key = { "h" + it.first.id }) { (msg, deleted) ->
                ViewerCardHistoryRow(msg) { CardHistoryText(msg, deleted, vm.emotes.rooms, badges, decor) }
            }
            item { Spacer(Modifier.height(24.dp)) }
        }
    }
}

/** [ViewerActions] on a moderator's user card (ui/mod). */
@Composable
fun ModCardViewerActions(card: app.ultraviolet.ui.mod.UserCardState, chatVm: ChannelChatViewModel, vm: ChannelViewModel, onDone: () -> Unit) {
    // onDone closes the card, as on everyone's card: left open behind the channel page, its sheet came back up
    // during a back swipe from there and broke the swipe.
    ViewerActions(card.userId, card.login, chatVm.blockedState(card.userId), chatVm.isMe(card.userId), chatVm, vm, vm.lines, onDone = onDone)
}

/**
 * What anyone can do with a user from chat: mention, reply to their last message, copy the name, open their
 * channel, block / unblock (logged in), and report on twitch.tv (Twitch has no report API).
 */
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
    val copy = rememberCopy()
    Column {
    app.ultraviolet.ui.live.GiftedSubsLine(lines, userId) // "Gifted N subs here", when chat said so
    CardActionRow {
        if (!isMe && chatVm.loggedIn) {
            CardAction(Icons.Default.AlternateEmail, stringResource(R.string.chat_mention), onClick = { vm.inserts.insert("@$login "); onDone() })
            // Derived, so a busy chat only recomposes this row when this user's last message changes.
            val last = remember(lines, userId) {
                derivedStateOf { lines.lastOrNull { it is ChatLine.Message && it.message.userId == userId && !it.deleted } as? ChatLine.Message }
            }.value
            if (last != null) {
                CardAction(Icons.AutoMirrored.Filled.Reply, stringResource(R.string.card_reply), onClick = { vm.replyTo(last.message); onDone() }, description = stringResource(R.string.card_reply_last))
            }
            // A whisper to them (ui/whispers).
            WhisperAction(userId, login, onDone)
        }
        // The channel's page (its stream is one tap from there).
        val openProfile = app.ultraviolet.ui.nav.LocalAppActions.current.openProfile
        CardAction(Icons.Default.AccountBox, stringResource(R.string.card_channel), onClick = { openProfile(login); onDone() }, description = stringResource(R.string.card_open_channel))
    }
    ChipRow {
        AssistChip(
            onClick = { copy(login, login) },
            label = { Text(stringResource(R.string.chat_copy_name)) },
        )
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
}
