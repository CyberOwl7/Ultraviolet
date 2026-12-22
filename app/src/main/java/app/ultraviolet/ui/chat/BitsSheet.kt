package app.ultraviolet.ui.chat

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CardGiftcard
import androidx.compose.material.icons.filled.Diamond
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import app.ultraviolet.R
import app.ultraviolet.twitch.publicapi.BitsResult
import app.ultraviolet.twitch.publicapi.BitsSpend
import app.ultraviolet.ui.common.compactCount
import app.ultraviolet.ui.theme.TwitchPurple
import app.ultraviolet.ui.theme.twitchPurpleText
import app.ultraviolet.websession.WebSessionPurpose

/**
 * Bits and subs for the channel (twitch.tv login): the viewer's Bits, cheering with them here (a confirmation first:
 * Bits spent are gone), and Twitch's own checkout for getting Bits, subscribing and gifting subs, opened in the app
 * signed in for that page only ([onPage]). Twitch sells Bits and subs only there; no API takes payments.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun BitsSheet(
    ui: BitsSheetUi,
    channel: String,
    onCheer: (Int, String) -> Unit,
    onPage: ((WebSessionPurpose) -> Unit)?,
    onDismiss: () -> Unit,
) {
    var amountText by rememberSaveable { mutableStateOf("100") }
    var message by rememberSaveable { mutableStateOf("") }
    var confirming by rememberSaveable { mutableStateOf(false) }
    val amount = amountText.toIntOrNull()?.takeIf { it >= BitsSpend.MIN_CHEER }
    val short = amount != null && ui.bits != null && amount > ui.bits
    val sending = ui.cheer is CheerState.Sending
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 16.dp).verticalScroll(rememberScrollState())) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.bits_title), style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                ui.bits?.let {
                    Icon(Icons.Default.Diamond, stringResource(R.string.rewards_bits, compactCount(it.coerceAtLeast(0))), Modifier.size(16.dp), tint = twitchPurpleText)
                    Text(" " + compactCount(it.coerceAtLeast(0)), style = MaterialTheme.typography.titleSmall)
                }
            }
            Text(stringResource(R.string.bits_cheer_title), style = MaterialTheme.typography.labelLarge, color = twitchPurpleText, modifier = Modifier.padding(top = 12.dp, bottom = 4.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                CHEER_AMOUNTS.forEach { a ->
                    FilterChip(
                        selected = amount == a,
                        onClick = { amountText = a.toString() },
                        label = { Text(compactCount(a.toLong())) },
                        leadingIcon = { Icon(Icons.Default.Diamond, null, Modifier.size(14.dp), tint = twitchPurpleText) },
                    )
                }
            }
            OutlinedTextField(
                value = amountText,
                onValueChange = { v -> amountText = v.filter(Char::isDigit).take(7) },
                label = { Text(stringResource(R.string.bits_cheer_amount)) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                isError = short,
                supportingText = if (short || ui.bits == null) {
                    {
                        Text(
                            if (short) stringResource(R.string.bits_need_more, compactCount(ui.bits ?: 0L))
                            else stringResource(R.string.bits_balance_unknown),
                        )
                    }
                } else null,
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = message,
                onValueChange = { message = it.take(MAX_MESSAGE) },
                label = { Text(stringResource(R.string.bits_cheer_message)) },
                modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
            )
            CheerStatus(ui.cheer, onInChat = onPage?.let { { it(WebSessionPurpose.BuyBits) } })
            Button(
                onClick = { confirming = true },
                enabled = amount != null && !short && !sending,
                colors = ButtonDefaults.buttonColors(containerColor = TwitchPurple),
                modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
            ) {
                Icon(Icons.Default.Diamond, null, Modifier.size(16.dp))
                Text("  " + stringResource(R.string.bits_cheer_button, exact(amount ?: 0)))
            }
            HorizontalDivider(Modifier.padding(vertical = 12.dp))
            Text(stringResource(R.string.bits_buy_title), style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(bottom = 4.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { onPage?.invoke(WebSessionPurpose.BuyBits) }, enabled = onPage != null) {
                    Icon(Icons.Default.Diamond, null, Modifier.size(16.dp), tint = twitchPurpleText)
                    Text(" " + stringResource(R.string.bits_get))
                }
                OutlinedButton(onClick = { onPage?.invoke(WebSessionPurpose.Subscribe) }, enabled = onPage != null) {
                    Icon(Icons.Default.Star, null, Modifier.size(16.dp))
                    Text(" " + stringResource(R.string.bits_subscribe))
                }
                OutlinedButton(onClick = { onPage?.invoke(WebSessionPurpose.GiftSubs) }, enabled = onPage != null) {
                    Icon(Icons.Default.CardGiftcard, null, Modifier.size(16.dp))
                    Text(" " + stringResource(R.string.bits_gift))
                }
            }
            Text(
                stringResource(R.string.bits_checkout_note),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 8.dp),
            )
        }
    }
    if (confirming && amount != null) {
        val shown = exact(amount)
        AlertDialog(
            onDismissRequest = { confirming = false },
            title = { Text(stringResource(R.string.bits_cheer_confirm_title, shown)) },
            text = { Text(stringResource(R.string.bits_cheer_confirm, shown, channel)) },
            confirmButton = {
                TextButton(onClick = { confirming = false; onCheer(amount, message) }) { Text(stringResource(R.string.bits_cheer_button, shown)) }
            },
            dismissButton = { TextButton(onClick = { confirming = false }) { Text(stringResource(R.string.rewards_cancel)) } },
        )
    }
}

/** The last cheer's outcome; when Twitch wants its own page, a button to cheer in Twitch's chat. */
@Composable
private fun CheerStatus(state: CheerState, onInChat: (() -> Unit)?) {
    val (text, isError) = when (state) {
        CheerState.Idle -> return
        is CheerState.Sending -> stringResource(R.string.bits_cheer_sending, exact(state.bits)) to false
        is CheerState.Done -> when (val r = state.result) {
            is BitsResult.Sent -> stringResource(R.string.bits_cheer_done, exact(state.bits)) to false
            BitsResult.IntegrityRequired -> stringResource(R.string.bits_cheer_integrity) to true
            is BitsResult.Refused -> stringResource(R.string.bits_cheer_refused, bitsRefusalText(r.code)) to true
            is BitsResult.Failed -> stringResource(R.string.bits_cheer_failed) to true
        }
    }
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(
            text,
            style = MaterialTheme.typography.bodySmall,
            color = if (isError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
            modifier = Modifier.weight(1f),
        )
        val integrity = (state as? CheerState.Done)?.result == BitsResult.IntegrityRequired
        if (integrity && onInChat != null) TextButton(onClick = onInChat) { Text(stringResource(R.string.bits_cheer_in_chat)) }
    }
}

/** Twitch's reason for refusing Bits, in words where it is a known one. */
@Composable
internal fun bitsRefusalText(code: String): String = when (code.uppercase()) {
    "INSUFFICIENT_BALANCE", "INSUFFICIENT_BITS_BALANCE", "NOT_ENOUGH_BITS" -> stringResource(R.string.bits_err_balance)
    "AUTOMOD_HELD", "AUTOMOD", "MESSAGE_HELD_BY_AUTOMOD" -> stringResource(R.string.bits_err_automod)
    "CHANNEL_INELIGIBLE", "CHANNEL_NOT_ELIGIBLE", "BITS_NOT_ENABLED" -> stringResource(R.string.bits_err_not_eligible)
    "USER_BANNED", "USER_SUSPENDED", "BANNED", "CHAT_BANNED" -> stringResource(R.string.bits_err_banned)
    "AMOUNT_BELOW_MINIMUM", "BELOW_MINIMUM_CHEER", "MINIMUM_BITS_NOT_MET" -> stringResource(R.string.bits_err_too_small)
    else -> code.lowercase().replace('_', ' ')
}

/** Quick amounts, as Twitch's own Bits card offers them. */
private val CHEER_AMOUNTS = listOf(1, 100, 500, 1_000, 5_000, 10_000)

/** Twitch's limit for a chat message (the cheer word goes in front). */
private const val MAX_MESSAGE = 480

/** An amount of Bits in full ("1,000"), for what is about to be spent. */
private fun exact(n: Int): String = java.text.NumberFormat.getIntegerInstance().format(n)
