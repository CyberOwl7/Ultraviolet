package app.ultraviolet.ui.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.outlined.Block
import androidx.compose.material.icons.outlined.MilitaryTech
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.ultraviolet.R
import app.ultraviolet.twitch.publicapi.ChatIdentity
import app.ultraviolet.twitch.publicapi.IdentityBadge
import app.ultraviolet.twitch.publicapi.NamedChatColor
import app.ultraviolet.ui.common.parseHexColor
import coil3.compose.AsyncImage

/**
 * The Chat Identity button left of the chat input: the badge that shows next to the viewer's name in this channel
 * (its own one, else the global one), or a plain badge icon when there is none. Shown with a twitch.tv login only.
 */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
fun ChatIdentityButton(vm: ChatIdentityViewModel, onClick: () -> Unit, onLongClick: (() -> Unit)? = null) {
    val ui by vm.ui.collectAsStateWithLifecycle()
    LaunchedEffect(vm) { if (ui.identity == null) vm.load() }
    // An icon button's size and round ripple, with a long press (holding it hides the message box: ChatInput).
    Box(
        Modifier.size(48.dp).clip(CircleShape).combinedClickable(
            onClick = onClick,
            onLongClick = onLongClick,
            onLongClickLabel = onLongClick?.let { stringResource(R.string.chat_input_hide) },
            role = androidx.compose.ui.semantics.Role.Button,
        ),
        contentAlignment = Alignment.Center,
    ) {
        val badge = ui.identity?.shownBadge
        if (badge?.imageUrl != null) {
            AsyncImage(badge.imageUrl, stringResource(R.string.identity_button), Modifier.size(26.dp))
        } else {
            Icon(Icons.Outlined.MilitaryTech, stringResource(R.string.identity_button))
        }
    }
}

/**
 * Twitch's Chat Identity, in the app: a preview of the name as it shows in this channel, the global badge, this
 * channel's badges (the subscriber badge, and a badge of its own instead of the global one) and the name colour.
 * A change is sent at a tap; [onPage] opens Twitch's page when Twitch wants its integrity check.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun ChatIdentitySheet(vm: ChatIdentityViewModel, channelName: String, onPage: (() -> Unit)?, onDismiss: () -> Unit) {
    val ui by vm.ui.collectAsStateWithLifecycle()
    val hasWebLogin by vm.hasWebLogin.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) {
        vm.clearLast()
        vm.load()
    }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 24.dp)) {
            Text(stringResource(R.string.identity_title), style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(bottom = 8.dp))
            val identity = ui.identity
            when {
                !hasWebLogin -> Note(stringResource(R.string.identity_needs_web_login))
                identity == null && ui.loadFailed -> Note(stringResource(R.string.identity_load_failed))
                identity == null -> Box(Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                else -> {
                    LastChange(ui, onPage)
                    Preview(identity, channelName)
                    Section(stringResource(R.string.identity_global), stringResource(R.string.identity_global_summary))
                    BadgeGrid(
                        identity.globalBadges, selected = identity.selectedGlobal, allowNone = true,
                        enabled = ui.busy == null, busy = ui.busy == "global",
                        onPick = vm::selectGlobal,
                    )
                    ChannelBadges(identity, channelName, ui.busy, vm::selectChannel)
                    NameColor(identity.chatColor, ui.busy, vm::setColor)
                }
            }
        }
    }
}

@Composable
private fun Note(text: String) {
    Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(vertical = 16.dp))
}

/** How the last change went, over the rest. */
@Composable
private fun LastChange(ui: IdentityUi, onPage: (() -> Unit)?) {
    val (text, error) = when (val last = ui.last) {
        null -> return
        IdentityChange.Done -> stringResource(R.string.identity_done) to false
        IdentityChange.ColorNotTaken -> stringResource(R.string.identity_color_not_taken) to true
        IdentityChange.IntegrityRequired -> stringResource(R.string.identity_integrity) to true
        is IdentityChange.Failed -> stringResource(R.string.identity_failed, last.reason.take(120)) to true
    }
    Row(Modifier.fillMaxWidth().padding(bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(
            text,
            style = MaterialTheme.typography.bodySmall,
            color = if (error) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
            modifier = Modifier.weight(1f),
        )
        if (ui.last == IdentityChange.IntegrityRequired && onPage != null) {
            TextButton(onClick = onPage) { Text(stringResource(R.string.identity_on_page)) }
        }
    }
}

/** The name as it shows in this channel: the subscriber badge, the picked badge, the name in its colour. */
@Composable
private fun Preview(identity: ChatIdentity, channelName: String) {
    Section(stringResource(R.string.identity_preview), stringResource(R.string.identity_preview_summary, channelName))
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(bottom = 12.dp)) {
        listOfNotNull(identity.subscriberBadge, identity.shownBadge).distinctBy { it.key }.forEach { b ->
            AsyncImage(b.imageUrl, b.title, Modifier.padding(end = 4.dp).size(22.dp))
        }
        Text(
            identity.displayName.ifEmpty { identity.login },
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            color = identity.chatColor?.let(::parseHexColor) ?: MaterialTheme.colorScheme.onSurface,
        )
    }
    HorizontalDivider()
}

@Composable
private fun Section(title: String, summary: String?) {
    Text(title, style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 12.dp))
    if (summary != null) {
        Text(summary, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(bottom = 8.dp))
    }
}

/** Badges to pick from, [selected] outlined; with [allowNone], a "no badge" tile first. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun BadgeGrid(
    badges: List<IdentityBadge>,
    selected: IdentityBadge?,
    allowNone: Boolean,
    enabled: Boolean,
    busy: Boolean,
    onPick: (IdentityBadge?) -> Unit,
) {
    if (busy) CircularProgressIndicator(Modifier.padding(bottom = 6.dp).size(18.dp), strokeWidth = 2.dp)
    if (badges.isEmpty() && !allowNone) {
        Text(stringResource(R.string.identity_no_badges), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        return
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(bottom = 8.dp)) {
        if (allowNone) {
            Tile(selected = selected == null, enabled = enabled, description = stringResource(R.string.identity_no_badge), onClick = { onPick(null) }) {
                Icon(Icons.Outlined.Block, null, Modifier.size(30.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        badges.forEach { b ->
            Tile(selected = selected?.key == b.key, enabled = enabled, description = b.title, onClick = { onPick(b) }) {
                AsyncImage(b.imageUrl, b.title, Modifier.size(36.dp))
            }
        }
    }
}

@Composable
private fun Tile(selected: Boolean, enabled: Boolean, description: String, onClick: () -> Unit, content: @Composable () -> Unit) {
    Box(
        Modifier.size(52.dp).clip(RoundedCornerShape(10.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .border(2.dp, if (selected) MaterialTheme.colorScheme.primary else Color.Transparent, RoundedCornerShape(10.dp))
            .clickable(enabled = enabled && !selected, onClickLabel = description, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { content() }
}

/**
 * This channel's badges: the subscriber badge (Twitch's to give), and the switch for a badge of its own instead of
 * the global one. Off goes back to the global one; on shows the badges to pick (one is sent at a tap).
 */
@Composable
private fun ChannelBadges(identity: ChatIdentity, channelName: String, busy: String?, onPick: (IdentityBadge?) -> Unit) {
    HorizontalDivider(Modifier.padding(top = 4.dp))
    Section(stringResource(R.string.identity_channel), stringResource(R.string.identity_channel_summary, channelName))
    Text(stringResource(R.string.identity_sub_badge), style = MaterialTheme.typography.labelLarge)
    val sub = identity.subscriberBadge
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 6.dp)) {
        if (sub != null) {
            AsyncImage(sub.imageUrl, sub.title, Modifier.padding(end = 8.dp).size(24.dp))
            Text(sub.title, style = MaterialTheme.typography.bodyMedium)
        } else {
            Text(stringResource(R.string.identity_not_subscribed), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
    // On while a badge is picked for the channel, or while the user is picking one.
    var picking by remember { mutableStateOf(false) }
    val on = identity.selectedChannel != null || picking
    Row(Modifier.fillMaxWidth().padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(stringResource(R.string.identity_custom_channel), style = MaterialTheme.typography.bodyMedium)
            Text(
                stringResource(R.string.identity_custom_channel_summary, channelName),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Switch(
            checked = on,
            enabled = busy == null && identity.channelId != null,
            onCheckedChange = { checked ->
                picking = checked
                if (!checked && identity.selectedChannel != null) onPick(null)
            },
        )
    }
    if (on) {
        // The channel's own badges, then the global ones not among them: any of them can stand in for the global one.
        val choices = (identity.channelBadges + identity.globalBadges).distinctBy { it.key }
        Spacer(Modifier.padding(top = 6.dp))
        BadgeGrid(
            choices, selected = identity.selectedChannel, allowNone = false,
            enabled = busy == null, busy = busy == "channel",
            onPick = { b -> if (b != null) onPick(b) },
        )
    }
}

/** The 15 colours everyone can pick, and "More colours" (a hex colour, Turbo and Prime only). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun NameColor(current: String?, busy: String?, onPick: (NamedChatColor?, String) -> Unit) {
    HorizontalDivider(Modifier.padding(top = 4.dp))
    Section(stringResource(R.string.identity_color), stringResource(R.string.identity_color_summary))
    if (busy == "color") CircularProgressIndicator(Modifier.padding(bottom = 6.dp).size(18.dp), strokeWidth = 2.dp)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        NamedChatColor.entries.forEach { c ->
            val selected = c.hex.equals(current, ignoreCase = true)
            Box(
                Modifier.size(40.dp).clip(CircleShape)
                    .background(parseHexColor(c.hex) ?: Color.Gray)
                    .border(3.dp, if (selected) MaterialTheme.colorScheme.onSurface else Color.Transparent, CircleShape)
                    .clickable(enabled = busy == null && !selected, onClickLabel = c.name) { onPick(c, c.hex) },
                contentAlignment = Alignment.Center,
            ) {
                if (selected) Icon(Icons.Default.Check, null, Modifier.size(20.dp), tint = Color.White)
            }
        }
    }
    var more by remember { mutableStateOf(current != null && NamedChatColor.ofHex(current) == null) }
    var hex by remember { mutableStateOf(current?.removePrefix("#").orEmpty()) }
    Row(
        Modifier.fillMaxWidth().padding(top = 12.dp).clip(RoundedCornerShape(10.dp)).clickable { more = !more }.padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Outlined.Palette, null)
        Spacer(Modifier.width(8.dp))
        Text(stringResource(R.string.identity_more_colors), style = MaterialTheme.typography.bodyMedium)
    }
    if (more) {
        val valid = hex.length == 6
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(32.dp).clip(CircleShape).background(parseHexColor("#$hex").takeIf { valid } ?: MaterialTheme.colorScheme.surfaceVariant))
            OutlinedTextField(
                value = hex,
                onValueChange = { t -> hex = t.removePrefix("#").filter { it.isDigit() || it.lowercaseChar() in 'a'..'f' }.take(6).uppercase() },
                prefix = { Text("#") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters),
                modifier = Modifier.weight(1f).padding(horizontal = 8.dp),
            )
            TextButton(onClick = { onPick(null, "#$hex") }, enabled = valid && busy == null) { Text(stringResource(R.string.identity_apply)) }
        }
        Text(stringResource(R.string.identity_more_colors_note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
