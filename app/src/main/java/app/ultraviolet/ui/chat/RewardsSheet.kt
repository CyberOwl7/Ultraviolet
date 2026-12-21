package app.ultraviolet.ui.chat

import androidx.compose.foundation.background
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Diamond
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.material.icons.filled.Stars
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SecondaryTabRow
import androidx.compose.material3.Switch
import androidx.compose.material3.Tab
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.ultraviolet.R
import app.ultraviolet.twitch.emotes.Emote
import app.ultraviolet.twitch.publicapi.ChannelPoints
import app.ultraviolet.twitch.publicapi.EmoteVariant
import app.ultraviolet.twitch.publicapi.RedeemResult
import app.ultraviolet.ui.common.clock
import app.ultraviolet.ui.common.compactCount
import app.ultraviolet.ui.common.parseHexColor
import coil3.compose.AsyncImage
import kotlinx.coroutines.delay

/**
 * The channel's rewards for the viewer (twitch.tv login): cost, what each asks, whether it can be redeemed now
 * (paused, sold out for this stream, resting, too expensive, waiting for the stream), and redeeming one, with a text
 * when it asks for one. When Twitch wants its integrity check for this, Twitch's own page (popout chat, signed in)
 * takes over. Power-ups (Twitch's own and custom ones, for points or Bits) are on their own tab, never in the
 * rewards list: Twitch's own points ones (highlight a message, a message in sub-only mode, unlock a random, chosen or
 * modified sub emote) are used here, the Bits ones on Twitch's page; the Bits balance shows in the header.
 *
 * The "redeem without asking" switch stays as the user left it (Settings store): on, a tap redeems rewards up to
 * [RewardsUi.quickRedeemMax] points (adjustable) at once, unless they ask for a text.
 *
 * The star on a reward makes it a favorite in this channel; "Favorites only" lists just those (both kept per channel).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RewardsSheet(
    ui: RewardsUi,
    onRedeem: (ChannelPoints.Reward, String?) -> Unit,
    /** The emotes the emote power-ups offer, and loading them (when one of their pickers opens). */
    emotes: PowerUpEmotes,
    onLoadEmotes: () -> Unit,
    /** A points power-up used: (it, its title, the message, the emote's id, the emote's name). */
    onPowerUp: (ChannelPoints.PowerUp, String, String?, String?, String?) -> Unit,
    /** The user's own Twitch emotes (null while unknown), for Gigantify an emote. */
    ownEmotes: List<Emote>?,
    /** Gigantify an emote used: (it, its title, the emote, the message). */
    onGigantify: (ChannelPoints.PowerUp, String, Emote, String) -> Unit,
    onPage: (() -> Unit)?,
    onQuickMax: (Int) -> Unit,
    onQuick: (Boolean) -> Unit,
    /** The star on a reward: a favorite in this channel, or no longer one. */
    onFavorite: (ChannelPoints.Reward, Boolean) -> Unit,
    /** The "Favorites only" switch for this channel. */
    onFavoritesOnly: (Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    var asking by remember { mutableStateOf<ChannelPoints.Reward?>(null) }
    var using by remember { mutableStateOf<ChannelPoints.PowerUp?>(null) }
    var gigantifying by remember { mutableStateOf<ChannelPoints.PowerUp?>(null) }
    val quick = ui.quickRedeem
    var editingLimit by remember { mutableStateOf(false) }
    var tab by rememberSaveable { mutableStateOf(0) }
    // Cooldowns count down while the sheet is open.
    val now by produceState(System.currentTimeMillis()) {
        while (true) {
            delay(1_000)
            value = System.currentTimeMillis()
        }
    }
    val sending = ui.state is RedeemState.Sending
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.rewards_title), style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                ui.bits?.let {
                    Icon(Icons.Default.Diamond, stringResource(R.string.rewards_bits, compactCount(it.coerceAtLeast(0))), Modifier.size(16.dp), tint = BitsPurple)
                    Text(" " + compactCount(it.coerceAtLeast(0)), style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(end = 12.dp))
                }
                ui.balance?.let {
                    Icon(Icons.Default.Stars, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.tertiary)
                    Text(" " + compactCount(it.coerceAtLeast(0)), style = MaterialTheme.typography.titleSmall)
                }
            }
            SecondaryTabRow(selectedTabIndex = tab) {
                Tab(selected = tab == 0, onClick = { tab = 0 }, text = { Text(stringResource(R.string.rewards_tab_rewards)) })
                Tab(selected = tab == 1, onClick = { tab = 1 }, text = { Text(stringResource(R.string.rewards_tab_power_ups)) })
            }
            RedeemStatus(ui.state, onPage)
            if (tab == 1) {
                PowerUpsList(ui.powerUps, ui.loading, ui.balance, ui.bits, ui.state, onUse = { using = it }, onGigantify = { gigantifying = it }, onPage)
            } else {
                QuickRow(quick, ui.quickRedeemMax, onToggle = onQuick, onEdit = { editingLimit = true })
                if (ui.rewards.isNotEmpty()) FavoritesOnlyRow(ui.favorites.only, onFavoritesOnly)
                val shown = ui.favorites.visible(ui.rewards)
                if (ui.live == false) {
                    Text(
                        stringResource(R.string.rewards_offline_note),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(bottom = 6.dp),
                    )
                }
                when {
                    ui.loading -> Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                    ui.rewards.isEmpty() -> Text(
                        stringResource(R.string.rewards_empty),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(vertical = 24.dp),
                    )
                    shown.isEmpty() -> Text(
                        stringResource(R.string.rewards_favorites_empty),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(vertical = 24.dp),
                    )
                    else -> LazyColumn(Modifier.fillMaxWidth().heightIn(max = 520.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        items(shown, key = { it.id }) { r ->
                            // Shown up front, greyed out: no tap that only ends in Twitch's "no".
                            val block = rewardBlock(r, ui.balance, now, ui.live, ui.refusedOffline, ui.seen)
                            // Offline, a cooldown or limit most likely means Twitch says no; it may still try (and learn).
                            val soft = block?.soft == true
                            RewardRow(
                                r, block?.let { blockText(it, now) }, dim = block != null,
                                busy = (ui.state as? RedeemState.Sending)?.rewardId == r.id,
                                favorite = r.id in ui.favorites.ids,
                                onFavorite = { onFavorite(r, it) },
                                onClick = if ((block == null || soft) && !sending) ({
                                    if (quick && !soft && canSkipAsking(r, ui.quickRedeemMax)) onRedeem(r, null) else asking = r
                                }) else null,
                            )
                        }
                    }
                }
            }
        }
    }
    asking?.let { r ->
        RedeemDialog(r, onConfirm = { text -> asking = null; onRedeem(r, text) }, onDismiss = { asking = null })
    }
    using?.let { p ->
        val title = powerUpTitle(p.type)
        PowerUpDialog(
            p, title, emotes, onLoadEmotes,
            onConfirm = { text, emote -> using = null; onPowerUp(p, title, text, emote?.id, emote?.token) },
            onDismiss = { using = null },
        )
    }
    gigantifying?.let { p ->
        val title = p.title?.takeIf { it.isNotBlank() } ?: powerUpTitle(p.type)
        GigantifyDialog(
            p, title, ownEmotes,
            onConfirm = { emote, text -> gigantifying = null; onGigantify(p, title, emote, text) },
            onDismiss = { gigantifying = null },
        )
    }
    if (editingLimit) {
        QuickLimitDialog(ui.quickRedeemMax, onSave = { editingLimit = false; onQuickMax(it) }, onDismiss = { editingLimit = false })
    }
}

/** Gigantify an emote can be used in the app: Twitch's own one, with its Bits price known (the mutation names it). */
internal fun canGigantifyHere(p: ChannelPoints.PowerUp): Boolean =
    p.type.uppercase() == "GIGANTIFY_AN_EMOTE" && (p.bits ?: 0) > 0

/** With the switch on, [r] is redeemed at a tap: it costs at most [max] points and asks for no text. */
internal fun canSkipAsking(r: ChannelPoints.Reward, max: Int): Boolean = !r.inputRequired && r.cost <= max

@Composable
private fun QuickRow(on: Boolean, max: Int, onToggle: (Boolean) -> Unit, onEdit: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(stringResource(R.string.rewards_quick), style = MaterialTheme.typography.bodyMedium)
            Text(
                stringResource(R.string.rewards_quick_summary, compactCount(max)),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        IconButton(onClick = onEdit) { Icon(Icons.Default.Edit, stringResource(R.string.rewards_quick_edit), Modifier.size(18.dp)) }
        Switch(checked = on, onCheckedChange = onToggle)
    }
}

@Composable
private fun FavoritesOnlyRow(on: Boolean, onToggle: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(bottom = 4.dp).toggleable(value = on, role = Role.Switch, onValueChange = onToggle),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(stringResource(R.string.rewards_favorites_only), style = MaterialTheme.typography.bodyMedium)
            Text(
                stringResource(R.string.rewards_favorites_only_summary),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Switch(checked = on, onCheckedChange = null)
    }
}

@Composable
private fun QuickLimitDialog(current: Int, onSave: (Int) -> Unit, onDismiss: () -> Unit) {
    var text by remember { mutableStateOf(current.toString()) }
    val value = text.toIntOrNull()
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.rewards_quick_limit_title)) },
        text = {
            OutlinedTextField(
                value = text,
                onValueChange = { t -> text = t.filter { it.isDigit() }.take(9) },
                label = { Text(stringResource(R.string.rewards_quick_limit_hint)) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier.fillMaxWidth(),
            )
        },
        confirmButton = { TextButton(onClick = { value?.let(onSave) }, enabled = value != null) { Text(stringResource(R.string.rewards_quick_limit_save)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.rewards_cancel)) } },
    )
}

/**
 * Power-ups: the points ones this channel has (Twitch's own used here, [onUse]), then the Bits ones (with their price
 * when known), used on Twitch's page.
 */
@Composable
private fun ColumnScope.PowerUpsList(
    powerUps: List<ChannelPoints.PowerUp>,
    loading: Boolean,
    balance: Long?,
    bits: Long?,
    state: RedeemState,
    onUse: (ChannelPoints.PowerUp) -> Unit,
    onGigantify: (ChannelPoints.PowerUp) -> Unit,
    onPage: (() -> Unit)?,
) {
    val (bitsOnes, pointsOnes) = powerUps.partition { it.bitsPriced }
    Text(
        stringResource(R.string.rewards_power_ups_note),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(vertical = 8.dp),
    )
    when {
        loading -> Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
        pointsOnes.isEmpty() -> Text(
            stringResource(R.string.rewards_power_ups_empty),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(vertical = 12.dp),
        )
        else -> LazyColumn(Modifier.fillMaxWidth().heightIn(max = 420.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            items(pointsOnes, key = { it.type }) { p ->
                val native = p.type in ChannelPoints.POINTS_POWER_UP_TYPES
                val blocker = if (native && balance != null && balance < p.cost) {
                    stringResource(R.string.rewards_need_more, compactCount((p.cost - balance).coerceAtLeast(0)))
                } else null
                PowerUpRow(
                    p, blocker,
                    busy = (state as? RedeemState.Sending)?.rewardId == p.type,
                    onClick = when {
                        !native -> onPage
                        blocker != null || state is RedeemState.Sending -> null
                        else -> ({ onUse(p) })
                    },
                )
            }
        }
    }
    if (bitsOnes.isNotEmpty()) {
        Text(
            stringResource(R.string.rewards_power_ups_bits_title),
            style = MaterialTheme.typography.labelLarge,
            color = BitsPurple,
            modifier = Modifier.padding(top = 12.dp, bottom = 4.dp),
        )
        Column(Modifier.fillMaxWidth().heightIn(max = 300.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            bitsOnes.forEach { p ->
                // Gigantify an emote works here when its price is known; the others (message effects,
                // celebrations, custom ones) on Twitch's page.
                val here = canGigantifyHere(p)
                val price = p.bits
                val blocker = if (here && bits != null && price != null && bits < price) {
                    stringResource(R.string.bits_need_more, compactCount(bits.coerceAtLeast(0)))
                } else null
                PowerUpRow(
                    p, blocker,
                    busy = (state as? RedeemState.Sending)?.rewardId == p.type,
                    onClick = when {
                        !here -> onPage
                        blocker != null || state is RedeemState.Sending -> onPage
                        else -> ({ onGigantify(p) })
                    },
                )
            }
        }
    } else Row(
        Modifier.fillMaxWidth().padding(top = 8.dp)
            .clip(RoundedCornerShape(12.dp))
            .then(if (onPage != null) Modifier.clickable(onClick = onPage) else Modifier)
            .padding(vertical = 8.dp, horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(40.dp).clip(RoundedCornerShape(10.dp)).background(BitsPurple.copy(alpha = 0.2f)), contentAlignment = Alignment.Center) {
            Icon(Icons.Default.Diamond, null, Modifier.size(22.dp), tint = BitsPurple)
        }
        Text(
            stringResource(R.string.rewards_power_ups_bits),
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.weight(1f).padding(horizontal = 12.dp),
        )
    }
    if (onPage != null) {
        TextButton(onClick = onPage, modifier = Modifier.align(Alignment.End)) { Text(stringResource(R.string.rewards_power_up_open)) }
    }
}

@Composable
private fun PowerUpRow(p: ChannelPoints.PowerUp, blocker: String?, busy: Boolean, onClick: (() -> Unit)?) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(vertical = 8.dp, horizontal = 4.dp)
            .alpha(if (blocker == null) 1f else 0.6f),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(40.dp).clip(RoundedCornerShape(10.dp)).background(parseHexColor(p.color) ?: MaterialTheme.colorScheme.surfaceVariant),
            contentAlignment = Alignment.Center,
        ) {
            if (p.imageUrl != null) AsyncImage(p.imageUrl, null, Modifier.size(28.dp))
        }
        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
            Text(
                p.title?.takeIf { it.isNotBlank() } ?: powerUpTitle(p.type),
                style = MaterialTheme.typography.bodyLarge,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            blocker?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
        if (busy) {
            CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
        } else if (p.bitsPriced) {
            Icon(Icons.Default.Diamond, null, Modifier.size(16.dp), tint = BitsPurple)
            Spacer(Modifier.width(2.dp))
            // Twitch doesn't always say a Bits price: then just "Bits", never a made-up number.
            Text(p.bits?.let { compactCount(it.coerceAtLeast(0)) } ?: stringResource(R.string.rewards_bits_price_unknown), style = MaterialTheme.typography.labelLarge)
        } else {
            Icon(Icons.Default.Stars, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.tertiary)
            Spacer(Modifier.width(2.dp))
            Text(compactCount(p.cost.coerceAtLeast(0)), style = MaterialTheme.typography.labelLarge)
        }
    }
}

@Composable
private fun powerUpTitle(type: String): String = when (type.uppercase()) {
    "SEND_HIGHLIGHTED_MESSAGE" -> stringResource(R.string.power_up_highlight)
    "RANDOM_SUB_EMOTE_UNLOCK" -> stringResource(R.string.power_up_random_emote)
    "CHOSEN_SUB_EMOTE_UNLOCK" -> stringResource(R.string.power_up_chosen_emote)
    "CHOSEN_MODIFIED_SUB_EMOTE_UNLOCK" -> stringResource(R.string.power_up_modified_emote)
    "SINGLE_MESSAGE_BYPASS_SUB_MODE" -> stringResource(R.string.power_up_sub_mode)
    "GIGANTIFY_AN_EMOTE" -> stringResource(R.string.power_up_gigantify)
    "MESSAGE_EFFECT" -> stringResource(R.string.power_up_message_effect)
    "CELEBRATION", "ON_SCREEN_CELEBRATION" -> stringResource(R.string.power_up_celebration)
    else -> type.lowercase().replace('_', ' ').replaceFirstChar { it.uppercase() }
}

/** Twitch's colour for Bits. */
internal val BitsPurple = Color(0xFF9147FF)

/** [block] as the row's short label. */
@Composable
private fun blockText(block: RewardBlock, now: Long): String = when (block) {
    RewardBlock.Paused -> stringResource(R.string.rewards_redeem_paused)
    RewardBlock.SoldOut -> stringResource(R.string.rewards_sold_out)
    RewardBlock.MyLimit -> stringResource(R.string.rewards_my_limit)
    is RewardBlock.Resting ->
        if (block.exact) stringResource(R.string.rewards_cooldown, clock((block.untilMs - now + 999).coerceAtLeast(0) / 1000))
        else stringResource(R.string.rewards_resting)
    is RewardBlock.NeedsPoints -> stringResource(R.string.rewards_need_more, compactCount(block.missing.coerceAtLeast(0)))
    RewardBlock.LiveOnly -> stringResource(R.string.rewards_live_only)
    RewardBlock.ProbablyLiveOnly -> stringResource(R.string.rewards_live_likely)
}

@Composable
private fun RewardRow(
    r: ChannelPoints.Reward,
    blocker: String?,
    dim: Boolean,
    busy: Boolean,
    favorite: Boolean,
    onFavorite: (Boolean) -> Unit,
    onClick: (() -> Unit)?,
) {
    // The star is apart from the rest: it works (and isn't greyed) while the reward can't be redeemed.
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        RewardContent(Modifier.weight(1f), r, blocker, dim, busy, onClick)
        IconButton(onClick = { onFavorite(!favorite) }) {
            Icon(
                if (favorite) Icons.Default.Star else Icons.Default.StarBorder,
                stringResource(if (favorite) R.string.rewards_unfavorite else R.string.rewards_favorite, r.title),
                Modifier.size(22.dp),
                tint = if (favorite) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun RewardContent(modifier: Modifier, r: ChannelPoints.Reward, blocker: String?, dim: Boolean, busy: Boolean, onClick: (() -> Unit)?) {
    Row(
        modifier.clip(RoundedCornerShape(12.dp))
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(vertical = 8.dp, horizontal = 4.dp)
            .alpha(if (dim) 0.5f else 1f),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(40.dp).clip(RoundedCornerShape(10.dp)).background(parseHexColor(r.color) ?: MaterialTheme.colorScheme.surfaceVariant),
            contentAlignment = Alignment.Center,
        ) {
            if (r.imageUrl != null) AsyncImage(r.imageUrl, null, Modifier.size(28.dp))
        }
        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
            Text(r.title, style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
            blocker?.let {
                Text(it, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.error, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            val detail = listOfNotNull(
                stringResource(R.string.rewards_sub_only).takeIf { r.subOnly },
                r.prompt?.takeIf { it.isNotBlank() },
            ).joinToString(" · ")
            if (detail.isNotEmpty()) {
                Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
        if (busy) {
            CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
        } else {
            Icon(Icons.Default.Stars, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.tertiary)
            Spacer(Modifier.width(2.dp))
            Text(compactCount(r.cost.coerceAtLeast(0)), style = MaterialTheme.typography.labelLarge)
        }
    }
}

/** What happened to the last redemption, over the list. */
@Composable
private fun RedeemStatus(state: RedeemState, onPage: (() -> Unit)?) {
    val (text, isError) = when (state) {
        RedeemState.Idle -> return
        is RedeemState.Sending -> stringResource(R.string.rewards_sending, state.title) to false
        is RedeemState.Done -> when (val r = state.result) {
            RedeemResult.Redeemed -> stringResource(R.string.rewards_done, state.title) to false
            is RedeemResult.Unlocked ->
                (r.token?.let { stringResource(R.string.power_up_unlocked, it) } ?: stringResource(R.string.rewards_done, state.title)) to false
            RedeemResult.IntegrityRequired -> stringResource(R.string.rewards_integrity) to true
            is RedeemResult.Refused -> stringResource(R.string.rewards_refused, state.title, refusalText(r.code)) to true
            is RedeemResult.Failed -> stringResource(R.string.rewards_failed, state.title) to true
        }
    }
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        ((state as? RedeemState.Done)?.result as? RedeemResult.Unlocked)?.let {
            AsyncImage(emoteUrl(it.emoteId), it.token, Modifier.padding(end = 8.dp).size(28.dp))
        }
        Text(
            text,
            style = MaterialTheme.typography.bodySmall,
            color = if (isError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
            modifier = Modifier.weight(1f),
        )
        val integrity = (state as? RedeemState.Done)?.result == RedeemResult.IntegrityRequired
        if (integrity && onPage != null) TextButton(onClick = onPage) { Text(stringResource(R.string.rewards_on_page)) }
    }
}

@Composable
private fun refusalText(code: String): String = when (code.uppercase()) {
    "NOT_ENOUGH_POINTS", "INSUFFICIENT_POINTS" -> stringResource(R.string.rewards_err_points)
    "EMOTE_ALREADY_ENTITLED", "ALREADY_UNLOCKED" -> stringResource(R.string.power_up_err_owned)
    "SUBS_ONLY" -> stringResource(R.string.power_up_err_subs_only)
    "AUTOMOD_HELD" -> stringResource(R.string.power_up_err_automod)
    "SLOW_MODE", "RATE_LIMITED", "REWARD_GLOBAL_COOLDOWN" -> stringResource(R.string.rewards_err_cooldown)
    "REWARD_MAX_PER_STREAM", "REWARD_MAX_PER_USER_PER_STREAM" -> stringResource(R.string.rewards_err_limit)
    "REWARD_COST_MISMATCH" -> stringResource(R.string.rewards_err_changed)
    "REWARD_DISABLED", "REWARD_FORBIDDEN", "NOT_AVAILABLE" -> stringResource(R.string.rewards_err_unavailable)
    "STREAM_NOT_LIVE" -> stringResource(R.string.rewards_err_offline)
    "MAX_PER_STREAM", "MAX_PER_USER_PER_STREAM", "NOT_IN_STOCK", "OUT_OF_STOCK" -> stringResource(R.string.rewards_err_limit)
    "GLOBAL_COOLDOWN", "COOLDOWN" -> stringResource(R.string.rewards_err_cooldown)
    "PROPERTIES_MISMATCH" -> stringResource(R.string.rewards_err_changed)
    "DISABLED", "PAUSED", "FORBIDDEN" -> stringResource(R.string.rewards_err_unavailable)
    else -> code.lowercase().replace('_', ' ')
}

@Composable
private fun RedeemDialog(r: ChannelPoints.Reward, onConfirm: (String?) -> Unit, onDismiss: () -> Unit) {
    var text by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(r.title) },
        text = {
            Column {
                r.prompt?.takeIf { it.isNotBlank() }?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
                if (r.inputRequired) {
                    OutlinedTextField(
                        value = text,
                        onValueChange = { text = it.take(MAX_TEXT) },
                        placeholder = { Text(stringResource(R.string.rewards_text_hint)) },
                        modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(text.takeIf { r.inputRequired }) }, enabled = !r.inputRequired || text.isNotBlank()) {
                Text(stringResource(R.string.rewards_redeem_for, compactCount(r.cost.coerceAtLeast(0))))
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.rewards_cancel)) } },
    )
}


/** Twitch's limit for a chat message, which a reward's text becomes. */
private const val MAX_TEXT = 500

/** An emote picked in a power-up's picker. */
private data class PickedEmote(val id: String, val token: String)

/**
 * Using one of Twitch's own points power-ups: a message to type (highlighted, sub-only mode), nothing to choose
 * (random emote), an emote (chosen) or an emote and how to change it (modified), then its price on the button.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PowerUpDialog(
    p: ChannelPoints.PowerUp,
    title: String,
    emotes: PowerUpEmotes,
    onLoadEmotes: () -> Unit,
    onConfirm: (String?, PickedEmote?) -> Unit,
    onDismiss: () -> Unit,
) {
    val type = p.type.uppercase()
    val message = type == "SEND_HIGHLIGHTED_MESSAGE" || type == "SINGLE_MESSAGE_BYPASS_SUB_MODE"
    val chosen = type == "CHOSEN_SUB_EMOTE_UNLOCK"
    val modified = type == "CHOSEN_MODIFIED_SUB_EMOTE_UNLOCK"
    var text by remember { mutableStateOf("") }
    var base by remember { mutableStateOf<EmoteVariant?>(null) }
    var picked by remember { mutableStateOf<PickedEmote?>(null) }
    if (chosen || modified) LaunchedEffect(Unit) { onLoadEmotes() }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(
                    stringResource(
                        when (type) {
                            "SEND_HIGHLIGHTED_MESSAGE" -> R.string.power_up_highlight_summary
                            "SINGLE_MESSAGE_BYPASS_SUB_MODE" -> R.string.power_up_sub_mode_summary
                            "RANDOM_SUB_EMOTE_UNLOCK" -> R.string.power_up_random_summary
                            "CHOSEN_SUB_EMOTE_UNLOCK" -> R.string.power_up_chosen_summary
                            else -> R.string.power_up_modified_summary
                        },
                    ),
                    style = MaterialTheme.typography.bodyMedium,
                )
                if (message) {
                    OutlinedTextField(
                        value = text,
                        onValueChange = { text = it.take(MAX_TEXT) },
                        placeholder = { Text(stringResource(R.string.power_up_message_hint)) },
                        modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
                    )
                }
                if (chosen || modified) {
                    when (emotes) {
                        PowerUpEmotes.Idle, PowerUpEmotes.Loading ->
                            Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                        PowerUpEmotes.Failed -> Text(
                            stringResource(R.string.power_up_emotes_failed),
                            color = MaterialTheme.colorScheme.error,
                            modifier = Modifier.padding(top = 12.dp),
                        )
                        is PowerUpEmotes.Ready -> {
                            val offered = emotes.emotes.filter { it.unlockable && (!modified || it.modifications.isNotEmpty()) }
                            if (offered.isEmpty()) {
                                Text(stringResource(R.string.power_up_no_emotes), modifier = Modifier.padding(top = 12.dp))
                            } else {
                                Text(stringResource(R.string.power_up_pick_emote), style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = 12.dp, bottom = 4.dp))
                                ChoiceGrid(offered, minCell = EMOTE_CELL) { e, cell ->
                                    val selected = if (modified) base?.id == e.id else picked?.id == e.id
                                    EmoteChoice(e.id, e.token, label = null, selected = selected, modifier = cell) {
                                        if (modified) {
                                            base = e
                                            picked = null
                                        } else {
                                            picked = PickedEmote(e.id, e.token)
                                        }
                                    }
                                }
                                base?.takeIf { modified }?.let { b ->
                                    Text(stringResource(R.string.power_up_pick_modifier), style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = 12.dp, bottom = 4.dp))
                                    ChoiceGrid(b.modifications, minCell = MODIFIER_CELL) { m, cell ->
                                        EmoteChoice(m.id, m.token, label = modifierLabel(m.modifierId), selected = picked?.id == m.id, modifier = cell) {
                                            picked = PickedEmote(m.id, m.token)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            val ready = when {
                message -> text.isNotBlank()
                chosen || modified -> picked != null
                else -> true
            }
            TextButton(onClick = { onConfirm(text.takeIf { message }, picked.takeIf { chosen || modified }) }, enabled = ready) {
                Text(stringResource(R.string.rewards_redeem_for, compactCount(p.cost.coerceAtLeast(0))))
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.rewards_cancel)) } },
    )
}

/**
 * [items] in even columns across the whole width: as many cells of at least [minCell] as fit, sharing out the rest,
 * so the grid fills the dialog instead of leaving a gap on the right. [item] gets its cell's width as a modifier.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun <T> ChoiceGrid(items: List<T>, minCell: Dp, item: @Composable (T, Modifier) -> Unit) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val gap = 4.dp
        val columns = ((maxWidth + gap) / (minCell + gap)).toInt().coerceAtLeast(1)
        // A hair under the exact share: rounded to pixels, the exact one can push a row's last cell onto the next.
        val cell = (maxWidth - gap * (columns - 1)) / columns - 0.5.dp
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(gap),
            verticalArrangement = Arrangement.spacedBy(gap),
            maxItemsInEachRow = columns,
        ) {
            items.forEach { item(it, Modifier.width(cell)) }
        }
    }
}

/** An emote's cell: its 40 dp picture and padding. */
private val EMOTE_CELL = 52.dp
/** A modifier's cell: room for its name ("Black & white") under the picture. */
private val MODIFIER_CELL = 88.dp

/** One emote to pick: its picture, a [label] under it (a modifier's name), outlined when [selected]. */
@Composable
private fun EmoteChoice(id: String, token: String, label: String?, selected: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Column(
        modifier.clip(RoundedCornerShape(8.dp))
            .border(2.dp, if (selected) MaterialTheme.colorScheme.primary else Color.Transparent, RoundedCornerShape(8.dp))
            .clickable(onClick = onClick)
            .padding(6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        AsyncImage(emoteUrl(id), token, Modifier.size(40.dp))
        if (label != null) {
            Text(label, style = MaterialTheme.typography.labelSmall, maxLines = 2, textAlign = TextAlign.Center, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** A modifier's name ("MOD_BW" → Black & white), or its code when Twitch has a new one. */
@Composable
private fun modifierLabel(modifierId: String): String = when (modifierId.uppercase().removePrefix("MOD_")) {
    "BW" -> stringResource(R.string.modifier_bw)
    "HF" -> stringResource(R.string.modifier_hf)
    "SG" -> stringResource(R.string.modifier_sg)
    "SQ" -> stringResource(R.string.modifier_sq)
    "TK" -> stringResource(R.string.modifier_tk)
    else -> modifierId.removePrefix("MOD_")
}

/** Twitch's picture of emote [id] (animated when it is). */
private fun emoteUrl(id: String) = "https://static-cdn.jtvnw.net/emoticons/v2/$id/default/dark/2.0"

/**
 * Gigantify an emote: one of the user's own Twitch emotes (not animated: Twitch enlarges still ones) and an optional
 * message before it, then the Bits price on the button.
 */
@Composable
private fun GigantifyDialog(
    p: ChannelPoints.PowerUp,
    title: String,
    ownEmotes: List<Emote>?,
    onConfirm: (Emote, String) -> Unit,
    onDismiss: () -> Unit,
) {
    var text by remember { mutableStateOf("") }
    var picked by remember { mutableStateOf<Emote?>(null) }
    val offered = remember(ownEmotes) { ownEmotes.orEmpty().filter { !it.animated }.distinctBy { it.id } }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(stringResource(R.string.power_up_gigantify_summary), style = MaterialTheme.typography.bodyMedium)
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it.take(MAX_TEXT - 50) },
                    placeholder = { Text(stringResource(R.string.bits_cheer_message)) },
                    modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
                )
                when {
                    ownEmotes == null -> Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                    offered.isEmpty() -> Text(stringResource(R.string.power_up_gigantify_none), modifier = Modifier.padding(top = 12.dp))
                    else -> {
                        Text(stringResource(R.string.power_up_gigantify_pick), style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = 12.dp, bottom = 4.dp))
                        ChoiceGrid(offered, minCell = EMOTE_CELL) { e, cell ->
                            EmoteChoice(e.id, e.name, label = null, selected = picked?.id == e.id, modifier = cell) { picked = e }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { picked?.let { onConfirm(it, text) } }, enabled = picked != null) {
                Text(stringResource(R.string.power_up_bits_for, compactCount((p.bits ?: 0).coerceAtLeast(0))))
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.rewards_cancel)) } },
    )
}
