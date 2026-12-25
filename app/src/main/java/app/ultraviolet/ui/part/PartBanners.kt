package app.ultraviolet.ui.part

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.ultraviolet.R
import app.ultraviolet.twitch.helix.Poll
import app.ultraviolet.twitch.helix.Prediction
import app.ultraviolet.twitch.publicapi.ResubOffer
import app.ultraviolet.twitch.publicapi.TakePartResult
import app.ultraviolet.twitch.publicapi.ViewerPart
import app.ultraviolet.ui.chat.BannerFrame
import app.ultraviolet.ui.chat.PollBanner
import app.ultraviolet.ui.chat.PredictionBanner
import app.ultraviolet.ui.common.Leaving
import app.ultraviolet.ui.common.clock
import app.ultraviolet.ui.common.rememberNow
import app.ultraviolet.ui.live.LiveBannerState
import app.ultraviolet.ui.nav.LocalAppActions
import app.ultraviolet.websession.WebSessionPurpose

/** The channel a banner belongs to, for taking part in what it shows. */
data class PartChannel(val id: String, val login: String)

/** Opens [channel]'s chat on Twitch's own page, signed in, where everything here can be done too. */
@Composable
internal fun rememberPartPage(channel: PartChannel): () -> Unit {
    val actions = LocalAppActions.current
    return { actions.openSignedInPage(channel.login, channel.id, WebSessionPurpose.Points) }
}

/** The prediction [p] over the chat, with the viewer's own points in it; a tap on an outcome puts points on it. */
@Composable
fun PredictionPart(p: Prediction, channel: PartChannel, vm: TakePartViewModel, onSpent: () -> Unit, onDismiss: () -> Unit) {
    val parts by vm.parts.collectAsStateWithLifecycle()
    val part = parts[channel.id]
    val over = p.status in LiveBannerState.FINAL
    LaunchedEffect(channel.id, p.id, over) { if (over) vm.refreshResult(channel.id, p.id) else vm.refresh(channel.id) }
    PredictionPart(p, part, rememberPartPage(channel), onDismiss) { outcomeId, points, id ->
        vm.predict(channel.id, p.id, outcomeId, points, id).also { if (it == TakePartResult.Done) onSpent() }
    }
}

@Composable
internal fun PredictionPart(
    p: Prediction,
    part: ViewerPart?,
    onPage: () -> Unit,
    onDismiss: () -> Unit,
    onPredict: suspend (outcomeId: String, points: Long, id: String) -> TakePartResult,
) {
    var picked by rememberSaveable(p.id) { mutableStateOf<String?>(null) }
    val bet = part?.bets?.get(p.id)
    val restriction = part?.restrictions?.get(p.id)
    val open = p.status == "ACTIVE"
    val now = if (open && part != null) rememberNow() else 0
    // Only shown: a phone whose clock is off must not close it early, Twitch says when it is locked.
    val left = p.locksAt?.toEpochMilli()?.minus(now)?.takeIf { now > 0 && it > 0 }
    val canPick = open && part != null && restriction == null
    PredictionBanner(
        p, onDismiss,
        bet = bet,
        note = when {
            part == null || p.status in LiveBannerState.FINAL -> null
            restriction != null -> restrictionText(restriction)
            !canPick -> null
            else -> listOfNotNull(
                stringResource(if (bet == null) R.string.part_predict_hint else R.string.part_predict_more),
                left?.let { stringResource(R.string.part_closes_in, clock(it / 1000)) },
            ).joinToString(" ")
        },
        // Twitch takes one viewer's points on one outcome only.
        onPick = if (canPick) ({ o -> picked = o.id }) else null,
    )
    p.outcomes.firstOrNull { it.id == picked }?.let { outcome ->
        PredictDialog(
            p, outcome, bet, part?.balance, open = canPick,
            onPredict = { points, id -> onPredict(outcome.id, points, id) },
            onPage = onPage, onDismiss = { picked = null },
        )
    }
}

/** The poll over the chat, with the viewer's own votes; a tap on a choice votes for it. */
@Composable
fun PollPart(poll: Poll, channel: PartChannel, vm: TakePartViewModel, onSpent: () -> Unit, onDismiss: () -> Unit) {
    val parts by vm.parts.collectAsStateWithLifecycle()
    LaunchedEffect(channel.id, poll.id) { if (poll.isActive) vm.refresh(channel.id) }
    PollPart(poll, parts[channel.id], rememberPartPage(channel), onDismiss) { choiceId, points, id ->
        vm.vote(channel.id, poll.id, choiceId, points, id).also { if (it == TakePartResult.Done && points > 0) onSpent() }
    }
}

@Composable
internal fun PollPart(
    poll: Poll,
    part: ViewerPart?,
    onPage: () -> Unit,
    onDismiss: () -> Unit,
    onVote: suspend (choiceId: String, points: Long, id: String) -> TakePartResult,
) {
    var picked by rememberSaveable(poll.id) { mutableStateOf<String?>(null) }
    val mine = part?.let { PartRules.pollOf(it, poll.id) }
    val extra = mine?.extraVoteCost
    val canPick = poll.isActive && mine != null && (!mine.voted || extra != null)
    PollBanner(
        poll, onDismiss,
        votes = mine?.votes.orEmpty(),
        note = when {
            !canPick -> null
            mine.voted -> stringResource(R.string.part_vote_more, exact(extra ?: 0))
            else -> stringResource(R.string.part_vote_hint)
        },
        onPick = if (canPick) ({ c -> picked = c.id }) else null,
    )
    val choice = poll.choices.firstOrNull { it.id == picked }
    if (choice != null && mine != null) {
        VoteDialog(
            poll, choice, mine, part.balance,
            onVote = { points, id -> onVote(choice.id, points, id) },
            onPage = onPage, onDismiss = { picked = null },
        )
    }
}

/** Twitch has a resubscription of the viewer's to announce in this channel's chat: offered over it, until shared or dismissed. */
@Composable
fun ResubPart(channel: PartChannel, vm: TakePartViewModel) {
    LaunchedEffect(channel.id) { vm.refresh(channel.id) }
    val parts by vm.parts.collectAsStateWithLifecycle()
    var sharing by rememberSaveable(channel.id) { mutableStateOf(false) }
    val offer = parts[channel.id]?.resub
    Leaving(offer) { ResubBanner(it, onShare = { sharing = true }, onDismiss = { vm.dismissResub(it) }) }
    if (sharing && offer != null) {
        ResubDialog(
            offer,
            onShare = { message, streak -> vm.shareResub(channel.id, channel.login, offer, message, streak) },
            onPage = rememberPartPage(channel),
            onDismiss = { sharing = false },
        )
    }
}

@Composable
internal fun ResubBanner(offer: ResubOffer, onShare: () -> Unit, onDismiss: () -> Unit) {
    BannerFrame(onDismiss) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Default.Star, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.primary)
            Text(
                pluralStringResource(R.plurals.part_resub_banner, offer.months, offer.months),
                style = MaterialTheme.typography.labelLarge,
                modifier = Modifier.weight(1f).padding(start = 6.dp),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            TextButton(onClick = onShare) { Text(stringResource(R.string.share)) }
        }
    }
}

@Composable
internal fun ResubDialog(
    offer: ResubOffer,
    onShare: suspend (message: String, withStreak: Boolean) -> TakePartResult,
    onPage: () -> Unit,
    onDismiss: () -> Unit,
) {
    var message by rememberSaveable { mutableStateOf("") }
    // Off: how long without a break is only shown when the viewer says so.
    var streak by rememberSaveable { mutableStateOf(false) }
    ActDialog(
        title = stringResource(R.string.part_resub_title),
        button = stringResource(R.string.share),
        enabled = true,
        doneText = stringResource(R.string.part_resub_done),
        resetError = message,
        send = { onShare(message, streak) },
        onPage = onPage,
        onDismiss = onDismiss,
        failedText = stringResource(R.string.part_resub_failed),
    ) { sending ->
        Text(stringResource(R.string.part_resub_explain), style = MaterialTheme.typography.bodyMedium)
        OutlinedTextField(
            value = message,
            onValueChange = { message = it.take(MESSAGE_MAX) },
            label = { Text(stringResource(R.string.part_resub_message)) },
            enabled = !sending,
            maxLines = 4,
            modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
        )
        if (offer.streakMonths > 0) {
            Row(
                Modifier.fillMaxWidth().padding(top = 8.dp).toggleable(streak, enabled = !sending, role = Role.Checkbox) { streak = it },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Checkbox(checked = streak, onCheckedChange = null, enabled = !sending, modifier = Modifier.padding(vertical = 12.dp))
                Text(
                    pluralStringResource(R.plurals.part_resub_streak, offer.streakMonths, offer.streakMonths),
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(start = 12.dp),
                )
            }
        }
    }
}

/** Twitch's limit for a chat message. */
private const val MESSAGE_MAX = 500
