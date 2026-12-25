package app.ultraviolet.ui.mod

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.ultraviolet.R
import app.ultraviolet.twitch.helix.Suspicion
import app.ultraviolet.twitch.helix.UnbanRequest
import app.ultraviolet.twitch.moderation.ModEvent
import app.ultraviolet.ui.common.EmptyState
import app.ultraviolet.ui.common.relativeTime

// The four moderation lists (AutoMod queue, unban requests, mod log, suspicious users), used by the moderation
// screen's tabs and, for AutoMod, by the queue sheet in the channel.

@Composable
fun AutoModQueue(items: List<ModEvent.AutoModHeld>, onResolve: (ModEvent.AutoModHeld, Boolean) -> Unit, modifier: Modifier = Modifier) {
    QueueList(items, { it.messageId }, stringResource(R.string.mod_automod_empty), modifier) { HeldMessage(it, onResolve) }
}

/** A message AutoMod holds, with why and the buttons for it. */
@Composable
internal fun HeldMessage(item: ModEvent.AutoModHeld, onResolve: (ModEvent.AutoModHeld, Boolean) -> Unit) {
    Text(item.user.display, fontWeight = FontWeight.Bold)
    Text(item.text, style = MaterialTheme.typography.bodyLarge)
    val why = when (item.reason) {
        "blocked_term" -> stringResource(R.string.mod_automod_reason_term)
        "blocked_link" -> stringResource(R.string.mod_automod_reason_link)
        else -> stringResource(R.string.mod_automod_reason_automod, item.category.orEmpty(), item.level ?: 0)
    }
    Text("$why · ${relativeTime(item.heldAt)}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 4.dp)) {
        Button(onClick = { onResolve(item, true) }) { Text(stringResource(R.string.mod_allow)) }
        OutlinedButton(onClick = { onResolve(item, false) }) { Text(stringResource(R.string.mod_deny)) }
    }
}

@Composable
fun UnbanRequestQueue(
    items: List<UnbanRequest>,
    loaded: Boolean,
    onResolve: (UnbanRequest, Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    QueueList(
        items,
        { it.id },
        stringResource(if (loaded) R.string.mod_unban_requests_empty else R.string.mod_card_loading),
        modifier,
    ) { UnbanRequestItem(it, onResolve) }
}

/** An unban request, with the buttons for it. */
@Composable
internal fun UnbanRequestItem(r: UnbanRequest, onResolve: (UnbanRequest, Boolean) -> Unit) {
    Text(r.userName.ifBlank { r.userLogin }, fontWeight = FontWeight.Bold)
    Text(r.text, style = MaterialTheme.typography.bodyLarge)
    Text(relativeTime(r.createdAt), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 4.dp)) {
        Button(onClick = { onResolve(r, true) }) { Text(stringResource(R.string.mod_unban)) }
        OutlinedButton(onClick = { onResolve(r, false) }) { Text(stringResource(R.string.mod_deny)) }
    }
}

@Composable
fun ModLog(items: List<ModEvent.Action>, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    QueueList(items, null, stringResource(R.string.mod_log_empty), modifier, cards = false) { a ->
        Text(describeAction(context, a), style = MaterialTheme.typography.bodyMedium)
        Text(relativeTime(a.timestamp), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline)
    }
}

@Composable
fun SuspiciousList(
    items: List<ModEvent.SuspiciousMessage>,
    onBan: (ModEvent.SuspiciousMessage) -> Unit,
    onMark: (ModEvent.SuspiciousMessage, Suspicion?) -> Unit,
    modifier: Modifier = Modifier,
) {
    QueueList(items, null, stringResource(R.string.mod_suspicious_empty), modifier) { s -> SuspiciousItem(s, { onBan(s) }, { onMark(s, it) }) }
}

/** A suspicious user's message, why they are suspicious, and the buttons for them; [more]: further ones. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SuspiciousItem(s: ModEvent.SuspiciousMessage, onBan: () -> Unit, onMark: (Suspicion?) -> Unit, more: @Composable () -> Unit = {}) {
    Text(s.user.display, fontWeight = FontWeight.Bold)
    Text(s.text, style = MaterialTheme.typography.bodyLarge)
    val flags = buildList {
        when (s.lowTrustStatus) {
            Suspicion.Restricted.event -> add(stringResource(R.string.mod_suspicious_restricted))
            Suspicion.Monitored.event -> add(stringResource(R.string.mod_suspicious_monitored))
        }
        when (s.banEvasion) {
            "likely" -> add(stringResource(R.string.mod_suspicious_evader_likely))
            "possible" -> add(stringResource(R.string.mod_suspicious_evader_possible))
        }
        if (s.sharedBanChannelIds.isNotEmpty()) add(pluralStringResource(R.plurals.mod_suspicious_shared_bans, s.sharedBanChannelIds.size, s.sharedBanChannelIds.size))
    }
    Text((flags + relativeTime(s.timestamp)).joinToString(" · "), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 4.dp)) {
        OutlinedButton(onClick = onBan) { Text(stringResource(R.string.mod_ban)) }
        SuspicionButton(Suspicion.entries.firstOrNull { it.event == s.lowTrustStatus }, known = true, onMark)
        more()
    }
}

@Composable
private fun <T> QueueList(
    items: List<T>,
    /** Null where Twitch may deliver the same event twice (EventSub is at-least-once): index keys then. */
    key: ((T) -> String)?,
    empty: String,
    modifier: Modifier,
    cards: Boolean = true,
    content: @Composable (T) -> Unit,
) {
    if (items.isEmpty()) {
        Box(modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
            EmptyState(Icons.Default.Shield, null, empty)
        }
        return
    }
    LazyColumn(
        modifier.fillMaxSize(),
        contentPadding = PaddingValues(12.dp),
        verticalArrangement = Arrangement.spacedBy(if (cards) 8.dp else 6.dp),
    ) {
        items(items, key = key) { item ->
            if (cards) {
                Card(Modifier.fillMaxWidth()) { Column(Modifier.padding(12.dp)) { content(item) } }
            } else {
                Column(Modifier.fillMaxWidth()) { content(item) }
            }
        }
    }
}
