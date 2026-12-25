package app.ultraviolet.ui.mod

import android.os.SystemClock
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.ultraviolet.R
import app.ultraviolet.mod.UserFlag
import app.ultraviolet.twitch.helix.Suspicion
import app.ultraviolet.twitch.helix.UnbanRequest
import app.ultraviolet.twitch.moderation.ModEvent
import app.ultraviolet.twitch.moderation.UserRef
import app.ultraviolet.ui.common.EmptyState
import app.ultraviolet.ui.common.relativeTime
import kotlinx.coroutines.delay

// What waits for a moderator (the AutoMod queue, unban requests, suspicious users), for the moderation view's tabs (ModView)
// and the list of all channels (AllQueuesScreen).

/** A user's name over their words; a tap opens their card, where there is one ([onClick]). */
@Composable
private fun QueueName(name: String, onClick: (() -> Unit)?) = Text(
    name,
    fontWeight = FontWeight.Bold,
    modifier = if (onClick != null) Modifier.clickable(onClickLabel = stringResource(R.string.mod_user_card), onClick = onClick) else Modifier,
)

@Composable
fun AutoModQueue(items: List<ModEvent.AutoModHeld>, onResolve: (ModEvent.AutoModHeld, Boolean) -> Unit, onUser: (UserRef) -> Unit) {
    QueueList(items, { it.messageId }, stringResource(R.string.mod_automod_empty)) { HeldMessage(it, onResolve) { onUser(it.user) } }
}

/** A message AutoMod holds, with why and the buttons for it. */
@Composable
internal fun HeldMessage(item: ModEvent.AutoModHeld, onResolve: (ModEvent.AutoModHeld, Boolean) -> Unit, onUser: (() -> Unit)? = null) {
    QueueName(item.user.display, onUser)
    Text(item.text, style = MaterialTheme.typography.bodyLarge)
    val why = when (item.reason) {
        "blocked_term" -> stringResource(R.string.mod_automod_reason_term)
        "blocked_link" -> stringResource(R.string.mod_automod_reason_link)
        else -> stringResource(R.string.mod_automod_reason_automod, item.category.orEmpty(), item.level ?: 0)
    }
    Text("$why · ${relativeTime(item.heldAt)}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline)
    HeldButtons(Modifier.padding(top = 4.dp)) { allow -> onResolve(item, allow) }
}

@Composable
fun UnbanRequestQueue(
    items: List<UnbanRequest>,
    loaded: Boolean,
    /** Null for those already answered. */
    onResolve: ((UnbanRequest, Boolean) -> Unit)?,
    onUser: (UnbanRequest) -> Unit,
) {
    QueueList(
        items,
        { it.id },
        stringResource(if (loaded) R.string.mod_unban_requests_empty else R.string.mod_card_loading),
    ) { UnbanRequestItem(it, onResolve) { onUser(it) } }
}

/** An unban request, with the buttons for it, or how it was answered. */
@Composable
internal fun UnbanRequestItem(r: UnbanRequest, onResolve: ((UnbanRequest, Boolean) -> Unit)?, onUser: (() -> Unit)? = null) {
    QueueName(r.userName.ifBlank { r.userLogin }, onUser)
    Text(r.text, style = MaterialTheme.typography.bodyLarge)
    Text(relativeTime(r.createdAt), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline)
    if (onResolve == null) {
        val by = r.moderatorLogin?.ifBlank { null }
        val what = stringResource(if (r.status == "approved") R.string.mod_requests_approved else R.string.mod_requests_denied)
        Text(
            listOfNotNull(if (by != null) stringResource(R.string.mod_requests_by, what, by) else what, relativeTime(r.resolvedAt).ifEmpty { null }).joinToString(" · "),
            style = MaterialTheme.typography.labelMedium,
            modifier = Modifier.padding(top = 4.dp),
        )
        r.resolutionText?.takeIf { it.isNotBlank() }?.let { Text("“$it”", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        return
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 4.dp)) {
        Button(onClick = { onResolve(r, true) }) { Text(stringResource(R.string.mod_unban)) }
        OutlinedButton(onClick = { onResolve(r, false) }) { Text(stringResource(R.string.mod_deny)) }
    }
}

/** Asks before an unban request is approved or denied, with room for a note to the user. */
@Composable
internal fun UnbanDecisionDialog(request: UnbanRequest, approve: Boolean, onDismiss: () -> Unit, onConfirm: (note: String) -> Unit) = ReasonDialog(
    title = stringResource(if (approve) R.string.mod_unban_request_approve_title else R.string.mod_unban_request_deny_title, request.userName.ifBlank { request.userLogin }),
    text = stringResource(R.string.mod_unban_request_note_text),
    confirm = stringResource(if (approve) R.string.mod_unban else R.string.mod_deny),
    reasonRequired = false,
    onDismiss = onDismiss,
    onConfirm = onConfirm,
)

@Composable
fun SuspiciousList(
    items: List<ModEvent.SuspiciousMessage>,
    onBan: (ModEvent.SuspiciousMessage) -> Unit,
    onMark: (ModEvent.SuspiciousMessage, Suspicion?) -> Unit,
    onUser: (UserRef) -> Unit,
) {
    QueueList(items, { it.messageId }, stringResource(R.string.mod_suspicious_empty)) { s ->
        SuspiciousItem(s, { onBan(s) }, { onMark(s, it) }, onUser = { onUser(s.user) })
    }
}

/** What Twitch or moderators say about a user: "restricted · likely ban evader · banned in 2 channels...". */
@Composable
fun flagText(flag: UserFlag): String = listOfNotNull(
    when (flag.mark) {
        Suspicion.Restricted -> stringResource(R.string.mod_suspicious_restricted)
        Suspicion.Monitored -> stringResource(R.string.mod_suspicious_monitored)
        null -> null
    },
    when (flag.evasion) {
        "likely" -> stringResource(R.string.mod_suspicious_evader_likely)
        "possible" -> stringResource(R.string.mod_suspicious_evader_possible)
        else -> null
    },
    if (flag.sharedBans > 0) pluralStringResource(R.plurals.mod_suspicious_shared_bans, flag.sharedBans, flag.sharedBans) else null,
).joinToString(" · ")

/** A suspicious user's message, why they are suspicious, and the buttons for them; [more]: further ones. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SuspiciousItem(
    s: ModEvent.SuspiciousMessage,
    onBan: () -> Unit,
    onMark: (Suspicion?) -> Unit,
    onUser: (() -> Unit)? = null,
    more: @Composable () -> Unit = {},
) {
    QueueName(s.user.display, onUser)
    Text(s.text, style = MaterialTheme.typography.bodyLarge)
    Text(listOfNotNull(UserFlag.of(s)?.let { flagText(it) }, relativeTime(s.timestamp)).joinToString(" · "), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 4.dp)) {
        OutlinedButton(onClick = onBan) { Text(stringResource(R.string.mod_ban_ellipsis)) }
        SuspicionButton(s.user.display, Suspicion.ofEvent(s.lowTrustStatus), known = true, onMark)
        more()
    }
}

@Composable
private fun <T> QueueList(
    items: List<T>,
    key: (T) -> String,
    empty: String,
    content: @Composable (T) -> Unit,
) {
    if (items.isEmpty()) {
        Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
            EmptyState(Icons.Default.Shield, null, empty)
        }
        return
    }
    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        items(items, key = key) { item ->
            Card(Modifier.fillMaxWidth()) { Column(Modifier.padding(12.dp)) { content(item) } }
        }
    }
}

/**
 * Allow and Deny for a held message. Both take two taps (the first turns into "Tap again" for a moment): a dialog for each
 * message would make a full queue a chore, and one tap is too easily a slip.
 */
@Composable
fun HeldButtons(modifier: Modifier = Modifier, onDecide: (allow: Boolean) -> Unit) =
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        TwoTapButton(stringResource(R.string.mod_allow), filled = true) { onDecide(true) }
        TwoTapButton(stringResource(R.string.mod_deny), filled = false) { onDecide(false) }
    }

@Composable
private fun TwoTapButton(label: String, filled: Boolean, onConfirmed: () -> Unit) {
    /** When it was tapped once; 0: it wasn't. */
    var armedAt by remember { mutableLongStateOf(0L) }
    val armed = armedAt != 0L
    if (armed) LaunchedEffect(armedAt) {
        delay(ARMED_MS)
        armedAt = 0L
    }
    val again = stringResource(R.string.mod_tap_again)
    val onClick = {
        val now = SystemClock.uptimeMillis()
        when {
            !armed -> armedAt = now
            // A double tap is one slip, not two decisions.
            now - armedAt >= SLIP_MS -> {
                armedAt = 0L
                onConfirmed()
            }
        }
    }
    // As wide as the wider of both words, so nothing moves under the finger.
    val content: @Composable RowScope.() -> Unit = {
        Box(contentAlignment = Alignment.Center) {
            listOf(label to !armed, again to armed).forEach { (text, shown) ->
                Text(text, if (shown) Modifier else Modifier.alpha(0f).clearAndSetSemantics {}, maxLines = 1)
            }
        }
    }
    when {
        armed -> Button(onClick, colors = ButtonDefaults.buttonColors(MaterialTheme.colorScheme.tertiary, MaterialTheme.colorScheme.onTertiary), content = content)
        filled -> FilledTonalButton(onClick, content = content)
        else -> OutlinedButton(onClick, content = content)
    }
}

/** How long the second tap is waited for. */
private const val ARMED_MS = 3_000L
private const val SLIP_MS = 300L
