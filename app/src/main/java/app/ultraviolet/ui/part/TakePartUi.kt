package app.ultraviolet.ui.part

import android.widget.Toast
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import app.ultraviolet.R
import app.ultraviolet.twitch.helix.Poll
import app.ultraviolet.twitch.helix.Prediction
import app.ultraviolet.twitch.publicapi.TakePart
import app.ultraviolet.twitch.publicapi.TakePartResult
import app.ultraviolet.twitch.publicapi.ViewerBet
import app.ultraviolet.twitch.publicapi.ViewerGql
import app.ultraviolet.twitch.publicapi.ViewerPart
import app.ultraviolet.twitch.publicapi.ViewerPoll
import app.ultraviolet.ui.chat.OutcomeLine
import app.ultraviolet.ui.common.ChipRow
import kotlinx.coroutines.launch

// Dialogs for taking part. Points only go after one of these named the amount and the user pressed its button.

/** The quick amounts of points offered; those the viewer can't give are left out. */
private val AMOUNTS = listOf(10L, 100L, 500L, 1_000L, 5_000L, 10_000L, 50_000L)

/** An amount of points in full ("12,345"), for what is about to be spent. */
internal fun exact(n: Long): String = java.text.NumberFormat.getIntegerInstance().format(n)

/** Putting points on [outcome]. [open] false: the prediction closed while this was up. */
@Composable
internal fun PredictDialog(
    prediction: Prediction,
    outcome: Prediction.Outcome,
    bet: ViewerBet?,
    balance: Long?,
    open: Boolean,
    onPredict: suspend (points: Long, id: String) -> TakePartResult,
    onPage: () -> Unit,
    onDismiss: () -> Unit,
) {
    val before = bet?.points ?: 0
    val most = minOf(TakePart.MAX_BET - before, balance ?: Long.MAX_VALUE).coerceAtLeast(0)
    PointsDialog(
        title = stringResource(R.string.part_pick_outcome, outcome.title),
        // More on top of an earlier prediction may be any amount.
        least = if (before > 0) 1 else TakePart.MIN_BET,
        most = most,
        balance = balance,
        closed = !open,
        button = { it?.let { n -> stringResource(R.string.part_bet_button, exact(n)) } ?: stringResource(R.string.part_bet_button_empty) },
        done = { stringResource(R.string.part_bet_done, exact(before + it), outcome.title) },
        send = onPredict,
        onPage = onPage,
        onDismiss = onDismiss,
    ) { points ->
        Text(prediction.title, style = MaterialTheme.typography.bodyMedium)
        Note(
            listOfNotNull(
                before.takeIf { it > 0 }?.let { stringResource(R.string.part_bet_in, exact(it)) },
                (before + (points ?: 0)).takeIf { points != null }?.let {
                    // What the viewer already has on it is part of the outcome's points.
                    val payout = TakePart.payout(it, outcome.channelPoints - before, prediction.outcomes.sumOf { o -> o.channelPoints } - before)
                    stringResource(R.string.part_bet_payout, exact(payout))
                },
                stringResource(R.string.part_bet_final),
            ).joinToString(" "),
        )
    }
}

/**
 * Asks for an amount of points between [least] and [most] and sends it. The same amount tried again after a lost answer
 * goes out under the same ID, which Twitch doesn't charge twice; closed and opened again, [UnansweredRequests] sees to it.
 */
@Composable
internal fun PointsDialog(
    title: String,
    least: Long,
    most: Long,
    balance: Long?,
    closed: Boolean,
    button: @Composable (Long?) -> String,
    done: @Composable (Long) -> String,
    send: suspend (points: Long, id: String) -> TakePartResult,
    onPage: () -> Unit,
    onDismiss: () -> Unit,
    about: @Composable (Long?) -> Unit,
) {
    var text by rememberSaveable { mutableStateOf("") }
    val points = text.toLongOrNull()?.takeIf { it > 0 }
    var refusals by rememberSaveable { mutableIntStateOf(0) }
    val id = rememberSaveable(points, refusals) { ViewerGql.newTransactionId() }
    val valid = points != null && points in least..most
    val doneText = points?.let { done(it) }.orEmpty()
    ActDialog(
        title = title,
        button = button(points),
        enabled = valid && !closed,
        doneText = doneText,
        resetError = points,
        send = { send(points ?: 0, id).also { if (isRefusal(it)) refusals++ } },
        onPage = onPage,
        onDismiss = onDismiss,
    ) { sending ->
        about(points?.takeIf { valid })
        balance?.let { Note(stringResource(R.string.part_balance, exact(it))) }
        OutlinedTextField(
            value = text,
            onValueChange = { t -> text = t.filter(Char::isDigit).take(9) },
            label = { Text(stringResource(R.string.part_bet_amount)) },
            singleLine = true,
            enabled = !sending && !closed,
            isError = points != null && !valid,
            supportingText = {
                when {
                    closed -> Text(stringResource(R.string.part_closed))
                    points != null && points > most -> Text(stringResource(R.string.part_bet_most, exact(most)))
                    points != null && points < least -> Text(stringResource(R.string.part_bet_min, exact(least)))
                    points != null && balance != null && balance > 0 && points * 2 >= balance ->
                        Text(stringResource(R.string.part_bet_much, (points * 100 / balance).toInt()))
                }
            },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
        )
        ChipRow {
            AMOUNTS.filter { it in least..most }.forEach { n ->
                AssistChip(onClick = { text = n.toString() }, enabled = !sending && !closed, label = { Text(exact(n)) })
            }
        }
    }
}

/** Voting for [choice]: the free vote, or another one for points where the streamer allows them. */
@Composable
internal fun VoteDialog(
    poll: Poll,
    choice: Poll.Choice,
    mine: ViewerPoll,
    balance: Long?,
    onVote: suspend (points: Long, id: String) -> TakePartResult,
    onPage: () -> Unit,
    onDismiss: () -> Unit,
) {
    // As it was when this opened: the vote itself makes it "voted".
    val cost = rememberSaveable { if (mine.voted) mine.extraVoteCost ?: 0 else 0 }
    var refusals by rememberSaveable { mutableIntStateOf(0) }
    val id = rememberSaveable(refusals) { ViewerGql.newTransactionId() }
    ActDialog(
        title = stringResource(R.string.part_vote_title, choice.title),
        button = if (cost > 0) stringResource(R.string.part_vote_button_points, exact(cost)) else stringResource(R.string.part_vote_button),
        enabled = poll.isActive && (balance == null || cost <= balance),
        doneText = stringResource(R.string.part_vote_done, choice.title),
        resetError = null,
        send = { onVote(cost, id).also { if (isRefusal(it)) refusals++ } },
        onPage = onPage,
        onDismiss = onDismiss,
    ) {
        Text(poll.title, style = MaterialTheme.typography.bodyMedium)
        if (cost > 0) {
            Note(listOfNotNull(stringResource(R.string.part_vote_extra, exact(cost)), balance?.let { stringResource(R.string.part_balance, exact(it)) }).joinToString(" "))
        } else {
            Note(stringResource(R.string.part_vote_free))
        }
        if (!poll.isActive) Note(stringResource(R.string.part_closed))
    }
}

/**
 * Twitch said no for good: the next try is a new request. After a lost answer (or while Twitch still works on it) the
 * same ID goes out again, so nothing is charged twice.
 */
internal fun isRefusal(r: TakePartResult): Boolean = r is TakePartResult.Refused && r.code != "TRANSACTION_IN_PROGRESS"

/**
 * A question with one button that sends something to Twitch: a spinner meanwhile, closed with a short note when it
 * worked, else the reason, with Twitch's own page where that can still do it.
 */
@Composable
internal fun ActDialog(
    title: String,
    button: String,
    enabled: Boolean,
    doneText: String,
    /** A change of this takes the last try's error away. */
    resetError: Any?,
    send: suspend () -> TakePartResult,
    onPage: () -> Unit,
    onDismiss: () -> Unit,
    failedText: String = stringResource(R.string.part_failed),
    content: @Composable (sending: Boolean) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    // Not saved: after a turn of the phone nothing waits for the answer here any more (the view model still does).
    var sending by remember { mutableStateOf(false) }
    var problem by remember(resetError) { mutableStateOf<TakePartResult?>(null) }
    AlertDialog(
        onDismissRequest = { if (!sending) onDismiss() },
        modifier = Modifier.widthIn(max = 560.dp),
        title = { Text(title) },
        text = {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
                content(sending)
                problem?.let { p ->
                    OutcomeLine(
                        problemText(p, failedText), isError = true, action = R.string.part_on_page,
                        onAction = { onDismiss(); onPage() }.takeIf { needsPage(p) },
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = enabled && !sending,
                onClick = {
                    sending = true
                    problem = null
                    scope.launch {
                        val result = send()
                        sending = false
                        if (result == TakePartResult.Done) {
                            Toast.makeText(context, doneText, Toast.LENGTH_SHORT).show()
                            onDismiss()
                        } else if (result == TakePartResult.AlreadyDone) {
                            onDismiss() // what the viewer has going is read again: that shows it
                        } else {
                            problem = result
                        }
                    }
                },
            ) {
                if (sending) CircularProgressIndicator(Modifier.padding(end = 8.dp).size(16.dp), strokeWidth = 2.dp)
                Text(button)
            }
        },
        dismissButton = { TextButton(onClick = onDismiss, enabled = !sending) { Text(stringResource(R.string.cancel)) } },
    )
}

@Composable
internal fun Note(text: String) =
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 6.dp))

/** Twitch's own page can still do it: its integrity check, or terms that only the user can accept there. */
internal fun needsPage(p: TakePartResult): Boolean =
    p == TakePartResult.IntegrityRequired || (p as? TakePartResult.Refused)?.code == "MUST_ACCEPT_TOS"

@Composable
private fun problemText(p: TakePartResult, failed: String): String = when (p) {
    TakePartResult.Done, TakePartResult.AlreadyDone -> ""
    TakePartResult.IntegrityRequired -> stringResource(R.string.part_integrity)
    is TakePartResult.Failed -> failed
    is TakePartResult.Refused -> if (p.code == "MUST_ACCEPT_TOS") {
        stringResource(R.string.part_terms)
    } else {
        stringResource(R.string.part_refused, refusalText(p))
    }
}

/** Twitch's reason in words where it is a known one. */
@Composable
private fun refusalText(p: TakePartResult.Refused): String = when (p.code) {
    "EVENT_NOT_ACTIVE", "POLL_NOT_ACTIVE", "NOT_FOUND", "POLL_NOT_FOUND", "NOT_CURRENTLY_REDEEMABLE" -> stringResource(R.string.part_err_closed)
    "NOT_ENOUGH_POINTS", "INSUFFICIENT_COMMUNITY_POINTS_BALANCE" -> stringResource(R.string.part_err_points)
    "MAX_POINTS_PER_EVENT" -> stringResource(R.string.part_err_max, exact(p.limit ?: TakePart.MAX_BET))
    "MULTIPLE_OUTCOMES" -> stringResource(R.string.part_err_other_outcome)
    "REGION_LOCKED", "CATEGORY_REGION_LOCKED" -> stringResource(R.string.part_err_region)
    "FORBIDDEN", "USER_FORBIDDEN", "USER_BANNED", "EVENT_MANAGER" -> stringResource(R.string.part_err_forbidden)
    "RATE_LIMITED", "TRANSACTION_IN_PROGRESS" -> stringResource(R.string.part_err_slow)
    "TOKENS_REQUIRED", "MULTI_CHOICE_VOTE_FORBIDDEN" -> stringResource(R.string.part_err_voted)
    "MAX_PER_STREAM" -> stringResource(R.string.part_err_goal_max)
    else -> p.code.lowercase().replace('_', ' ')
}

/** Why Twitch doesn't let the viewer predict here ([ViewerPart.restrictions]), in words. */
@Composable
internal fun restrictionText(restriction: String): String = stringResource(
    when (restriction) {
        "CAN_MANAGE_PREDICTIONS" -> R.string.part_blocked_manage
        "REGION_LOCKED" -> R.string.part_blocked_region
        "CATEGORY_REGION_LOCKED" -> R.string.part_blocked_category
        else -> R.string.part_blocked
    },
)
