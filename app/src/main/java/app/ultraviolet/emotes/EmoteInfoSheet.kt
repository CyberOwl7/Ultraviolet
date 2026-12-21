package app.ultraviolet.emotes

import android.content.ClipData
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.outlined.StarBorder
import androidx.compose.material3.AssistChip
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.ultraviolet.R
import app.ultraviolet.twitch.emotes.Emote
import app.ultraviolet.twitch.emotes.EmoteProvider
import app.ultraviolet.ui.common.Browser
import coil3.compose.AsyncImage
import kotlinx.coroutines.launch

/**
 * Shows the info sheet for emotes tapped in chat ([EmoteTaps]). Put one on each screen that shows chat (the channel
 * screen has it); [emotes] answers what can be used there.
 */
@Composable
fun EmoteInfoHost(emotes: ChatEmotes) {
    // Taps count only while a host is there to show them (see EmoteTaps.tap).
    DisposableEffect(Unit) {
        EmoteTaps.hostShown(true)
        onDispose { EmoteTaps.hostShown(false) }
    }
    val tap by EmoteTaps.tapped.collectAsStateWithLifecycle()
    tap?.let { EmoteInfoSheet(it, emotes, onDismiss = EmoteTaps::dismiss) }
}

/** An emote's details: large image, name, service, kind, owner or creator, whether it works here, and actions. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EmoteInfoSheet(tap: EmoteTap, emotes: ChatEmotes, onDismiss: () -> Unit) {
    val details by produceState<EmoteDetails?>(null, tap) {
        value = runCatching { emotes.describe(tap) }.getOrNull()
            ?: EmoteDetails(tap.emote, EmoteDetails.Scope.Unknown, owner = null, usableHere = null, pageUrl = EmoteDetails.pageUrl(tap.emote))
    }
    val usage by emotes.usage.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    val emote = details?.emote ?: tap.emote

    // A short screen (a phone in landscape): the sheet opens all the way (half-open, only the image showed and the
    // details needed a swipe up). If it's also wide, the emote sits beside its details (same size as portrait); a short,
    // narrow window (split screen) keeps the stacked layout, where a wide emote would squeeze the details.
    val config = LocalConfiguration.current
    val short = config.screenHeightDp < SHORT_SCREEN_DP
    val beside = short && config.screenWidthDp >= BESIDE_MIN_WIDTH_DP
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = short)
    // Turned to landscape with the sheet half-open (rotation doesn't recreate the activity, so the state above keeps
    // its half-open stop): open it the rest of the way.
    LaunchedEffect(short) { if (short && sheetState.currentValue == SheetValue.PartiallyExpanded) sheetState.expand() }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        val info: @Composable ColumnScope.() -> Unit = {
            Text(emote.name, style = MaterialTheme.typography.headlineSmall)
            Text(
                listOfNotNull(emote.provider.label, kindText(emote, details), stringResource(R.string.emote_info_zero_width).takeIf { emote.zeroWidth })
                    .joinToString("  ·  "),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            details?.let { d ->
                d.owner?.let { owner ->
                    Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        AsyncImage(owner.profileImageUrl.ifBlank { null }, null, Modifier.size(20.dp).clip(CircleShape))
                        Text(
                            stringResource(if (emote.provider == EmoteProvider.Twitch) R.string.emote_info_owner else R.string.emote_info_channel, owner.displayName),
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.padding(start = 6.dp),
                        )
                    }
                }
                emote.creator?.let {
                    Text(stringResource(R.string.emote_info_creator, it), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 4.dp))
                }
                val usable = d.usableHere
                Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (usable != null) {
                        Icon(
                            if (usable) Icons.Default.CheckCircle else Icons.Default.Block, null,
                            tint = if (usable) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                    Text(
                        stringResource(
                            when (usable) {
                                true -> R.string.emote_info_usable
                                false -> R.string.emote_info_not_usable
                                null -> R.string.emote_info_usable_unknown
                            },
                        ),
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(start = 6.dp),
                    )
                }
            }
            Spacer(Modifier.height(16.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp, if (beside) Alignment.Start else Alignment.CenterHorizontally)) {
                val favorite = usage.isFavorite(emote.key)
                AssistChip(
                    onClick = { emotes.toggleFavorite(emote) },
                    label = { Text(stringResource(if (favorite) R.string.emote_info_unfavorite else R.string.emote_info_favorite)) },
                    leadingIcon = { Icon(if (favorite) Icons.Default.Star else Icons.Outlined.StarBorder, null) },
                )
                AssistChip(
                    onClick = { scope.launch { clipboard.setClipEntry(ClipEntry(ClipData.newPlainText(emote.name, emote.name))) } },
                    label = { Text(stringResource(R.string.emote_info_copy)) },
                    leadingIcon = { Icon(Icons.Default.ContentCopy, null) },
                )
                details?.pageUrl?.let { url ->
                    AssistChip(
                        onClick = { Browser.open(context, url) },
                        label = {
                            Text(
                                if (emote.provider == EmoteProvider.Twitch) stringResource(R.string.emote_info_open_channel)
                                else stringResource(R.string.emote_info_open_page, emote.provider.label),
                            )
                        },
                        leadingIcon = { Icon(Icons.AutoMirrored.Filled.OpenInNew, null) },
                    )
                }
            }
        }
        // Scrolls, so the buttons are reachable when everything doesn't fit (short screens).
        val outer = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp).navigationBarsPadding().padding(bottom = 16.dp)
        if (beside) {
            Row(
                outer,
                horizontalArrangement = Arrangement.spacedBy(24.dp, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                EmoteImage(emote, 112.dp, maxWidth = 280.dp)
                Column(Modifier.weight(1f, fill = false), horizontalAlignment = Alignment.Start, content = info)
            }
        } else {
            Column(outer, horizontalAlignment = Alignment.CenterHorizontally) {
                EmoteImage(emote, 112.dp, maxWidth = 280.dp)
                Spacer(Modifier.height(12.dp))
                info()
            }
        }
    }
}

/** Below this height (dp) the emote sheet opens fully (phones in landscape). */
private const val SHORT_SCREEN_DP = 480

/** On a short screen at least this wide (dp), the emote sits beside its details rather than above them. */
private const val BESIDE_MIN_WIDTH_DP = 600

/** "Tier 2 subscriber emote", "Follower emote", "Channel emote", "Global emote", ... or null when unknown. */
@Composable
private fun kindText(emote: Emote, details: EmoteDetails?): String? {
    val scope = details?.scope ?: return null
    if (emote.provider != EmoteProvider.Twitch) {
        return when (scope) {
            EmoteDetails.Scope.Channel -> stringResource(R.string.emote_kind_channel)
            EmoteDetails.Scope.Global -> stringResource(R.string.emote_kind_global)
            EmoteDetails.Scope.Unknown -> null
        }
    }
    return when (emote.type) {
        "subscriptions" -> emote.tier.removeSuffix("000").toIntOrNull()?.let { stringResource(R.string.emote_kind_sub_tier, it) }
            ?: stringResource(R.string.emote_kind_sub)
        "bitstier" -> stringResource(R.string.emote_kind_bits)
        "follower" -> stringResource(R.string.emote_kind_follower)
        "globals", "smilies" -> stringResource(R.string.emote_kind_global)
        "hypetrain" -> stringResource(R.string.emote_kind_hypetrain)
        "rewards" -> stringResource(R.string.emote_kind_rewards)
        "limitedtime" -> stringResource(R.string.emote_kind_limited)
        "prime" -> stringResource(R.string.emote_kind_prime)
        "turbo" -> stringResource(R.string.emote_kind_turbo)
        "channelpoints" -> stringResource(R.string.emote_kind_channel_points)
        "twofactor" -> stringResource(R.string.emote_kind_two_factor)
        else -> if (scope == EmoteDetails.Scope.Channel) stringResource(R.string.emote_kind_channel) else null
    }
}
