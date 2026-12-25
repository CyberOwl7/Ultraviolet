package app.ultraviolet.ui.channel

import android.content.Context
import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.foundation.text.appendInlineContent
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Reply
import androidx.compose.material.icons.filled.AccountBox
import androidx.compose.material.icons.filled.AlternateEmail
import androidx.compose.material.icons.filled.Campaign
import androidx.compose.material.icons.filled.CardGiftcard
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Diamond
import androidx.compose.material.icons.filled.EmojiEmotions
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Flag
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.HowToVote
import androidx.compose.material.icons.filled.LiveTv
import androidx.compose.material.icons.filled.LocalFireDepartment
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.Stars
import androidx.compose.material.icons.filled.Train
import androidx.compose.material.icons.filled.Translate
import androidx.compose.material.icons.filled.Tv
import androidx.compose.material.icons.filled.VolunteerActivism
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.runtime.remember
import androidx.compose.ui.draw.BlurredEdgeTreatment
import androidx.compose.ui.draw.blur
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.text.TextLayoutResult
import app.ultraviolet.twitch.moderation.ModEventCards
import app.ultraviolet.ui.common.MenuEntry
import app.ultraviolet.ui.theme.Flame
import app.ultraviolet.ui.theme.TwitchPurple
import app.ultraviolet.ui.theme.isDark
import app.ultraviolet.ui.theme.twitchPurpleText
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.isSpecified
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.Placeholder
import androidx.compose.ui.text.PlaceholderVerticalAlign
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import app.ultraviolet.chat.DeletedStyle
import app.ultraviolet.ui.mod.HeldButtons
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.toColorInt
import app.ultraviolet.emotes.Cheers
import app.ultraviolet.emotes.GifPreviews
import app.ultraviolet.R
import app.ultraviolet.ui.common.compactCount
import app.ultraviolet.chat.ChatLog
import app.ultraviolet.chat.TimestampStyle
import app.ultraviolet.twitch.chat.ChatMessage
import app.ultraviolet.twitch.chat.NoticeCategory
import app.ultraviolet.twitch.chat.NoticeKinds
import app.ultraviolet.twitch.live.ChannelEventCards
import app.ultraviolet.twitch.publicapi.ChannelPoints
import app.ultraviolet.twitch.stream.StreamEvent
import coil3.compose.AsyncImage
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import app.ultraviolet.ui.common.AppMenuItem
import app.ultraviolet.ui.common.rememberCopy

// Rendering of the chat lines that aren't plain messages (cards for subs, raids, announcements, redemptions on your
// own channel) and the bits that go in front of a message (time, the channel it came from). ChatList places them.

/** Real blur for deleted messages needs Android 12. */
val canBlur: Boolean get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S

/**
 * For "14:05", "2:05:09 PM", ... as Settings › Chat says, in 12 or 24 hours and with the date order of Settings ›
 * Appearance › Date and time (the phone's by default); null for no time. The settings are read each call, the
 * formatter is reused.
 */
fun chatTimeFormatter(context: Context, style: TimestampStyle): DateTimeFormatter? {
    if (style == TimestampStyle.None) return null
    val prefs = app.ultraviolet.settings.AppDateTime
    val time = prefs.timePattern(prefs.is24Hour(context), seconds = style == TimestampStyle.Seconds)
    val pattern = if (style == TimestampStyle.WithDate) prefs.shortDatePattern(prefs.prefs.date) + " " + time else time
    val locale = Locale.getDefault()
    val zone = ZoneId.systemDefault()
    return timeFormatters.getOrPut(Triple(pattern, locale, zone)) { DateTimeFormatter.ofPattern(pattern, locale).withZone(zone) }
}

/** (pattern, locale, zone) -> its formatter: few ever, so kept. */
private val timeFormatters = ConcurrentHashMap<Triple<String, Locale, ZoneId>, DateTimeFormatter>()

/** The full date and time of a message, for its long-press menu. */
fun formatFullTime(context: Context, millis: Long): String = app.ultraviolet.settings.AppDateTime.full(context, millis)

fun ChatMessage.sentAtMillis(): Long = ChatLog.sentAt(this)

/**
 * What goes before a message's badges: its time (when shown) and, in Shared Chat or the multi-view, the channel it
 * came from (avatar or name). Returns the text and its inline images. Callers report an unknown channel
 * ([requestUnknownChannel]).
 */
fun chatPrefix(
    m: ChatMessage,
    time: String?,
    decor: ChatDecor,
    fontSize: TextUnit,
    muted: Color,
): Pair<AnnotatedString, Map<String, InlineTextContent>>? {
    val tag = decor.markFor(m)?.let { decor.channels[it] }
    val marker = if (decor.markAllChannels) app.ultraviolet.chat.SharedMarker.Name else decor.prefs.sharedMarker
    if (time == null && (tag == null || marker == app.ultraviolet.chat.SharedMarker.None)) return null
    val inline = HashMap<String, InlineTextContent>()
    val text = buildAnnotatedString {
        if (time != null) withStyle(SpanStyle(color = muted, fontSize = (fontSize.value * 0.8f).sp)) { append("$time ") }
        if (tag != null) when (marker) {
            app.ultraviolet.chat.SharedMarker.Avatar -> {
                val key = "c:${tag.id}"
                appendInlineContent(key, "[${tag.name}]")
                append(' ')
                val size = (fontSize.value * 1.3f).sp
                inline[key] = InlineTextContent(Placeholder(size, size, PlaceholderVerticalAlign.Center)) {
                    ChannelMark(tag)
                }
            }
            app.ultraviolet.chat.SharedMarker.Name -> withStyle(
                SpanStyle(
                    color = if (tag.color.isSpecified) tag.color else muted,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = fontSize * LABEL_SIZE,
                ),
            ) { append(tag.name + " · ") }
            app.ultraviolet.chat.SharedMarker.None -> Unit
        }
    }
    return text to inline
}

/** Asks for the channel [m] is marked with when nobody looked it up yet (ChatDecor.onUnknownChannel). */
fun requestUnknownChannel(m: ChatMessage, decor: ChatDecor) {
    val channelId = decor.markFor(m) ?: return
    if (decor.channels[channelId] == null) decor.onUnknownChannel?.invoke(channelId)
}

/** A channel's avatar as a chat mark; its initial on a coloured disc until (or if no) avatar is known. */
@Composable
private fun ChannelMark(tag: ChatChannelTag) {
    Box(
        Modifier.fillMaxSize().clip(CircleShape).background(if (tag.color.isSpecified) tag.color else MaterialTheme.colorScheme.secondaryContainer),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            (tag.name.ifBlank { tag.login }).take(1).uppercase(),
            color = MaterialTheme.colorScheme.onSecondaryContainer,
            fontSize = 9.sp, fontWeight = FontWeight.Bold, maxLines = 1,
        )
        if (tag.avatarUrl != null) AsyncImage(tag.avatarUrl, tag.name, Modifier.fillMaxSize().clip(CircleShape))
    }
}

/** A card for a sub, gift, raid, announcement, watch streak, ...: icon, Twitch's text, the viewer's words, dismiss. */
@Composable
fun EventRow(line: ChatEventLine, fontSize: TextUnit, decor: ChatDecor, mod: ChatModHooks? = null) {
    val info = line.info
    val accent = eventAccent(line)
    val tag = info.sourceChannelId?.let { decor.channels[it] } ?: if (decor.markAllChannels || decor.sharedChat) decor.channels[info.channelId] else null
    if (info.category.isQuiet) {
        QuietEventRow(line, accent, tag?.name, fontSize, mod)
        return
    }
    // A shoutout or a raid out opens the channel it's for, like a channel link in chat (the stream when live, its page when not).
    val links = LocalUriHandler.current
    val opens = if ((info.category == NoticeCategory.SHOUTOUT || info.category == NoticeCategory.RAID_OUT) && info.login.isNotBlank()) {
        Modifier.clickable { links.openUri(app.ultraviolet.channels.twitchChannelUrl(info.login)) }
    } else {
        Modifier
    }
    Row(
        Modifier.fillMaxWidth()
            .padding(vertical = 3.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(accent.copy(alpha = 0.14f))
            .drawBehind { drawRect(accent, size = Size(3.dp.toPx(), size.height)) }
            .then(opens),
        verticalAlignment = Alignment.Top,
    ) {
        Icon(eventIcon(info.category), null, tint = accent, modifier = Modifier.padding(start = 11.dp, top = 8.dp).size(18.dp))
        Column(Modifier.weight(1f).padding(horizontal = 8.dp, vertical = 7.dp)) {
            if (tag != null) {
                ChatLabel(stringResource(R.string.chat_shared_from, tag.name), fontSize, MaterialTheme.colorScheme.outline)
            }
            Text(headline(line), fontSize = fontSize, lineHeight = fontSize * LINE_HEIGHT, fontWeight = FontWeight.SemiBold)
            line.info.params["detail"]?.let { ChatLabel(it, fontSize, MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 4) }
            if (line.recipients.isNotEmpty()) {
                ChatLabel(
                    pluralStringResource(R.plurals.chat_gift_recipients, line.recipients.size, line.recipients.size, line.recipients.joinToString(", ")),
                    fontSize, MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 3,
                )
            }
            line.userMessage?.let { m ->
                if (line.deleted && mod != null) {
                    // Moderators still read what it was, as with any deleted message.
                    ChatLabel(m.text + "  " + stringResource(R.string.chat_deleted_note), fontSize, MaterialTheme.colorScheme.outline, maxLines = 6)
                } else if (line.deleted) {
                    Text(
                        stringResource(R.string.chat_deleted_placeholder),
                        fontSize = fontSize,
                        lineHeight = fontSize * LINE_HEIGHT,
                        color = MaterialTheme.colorScheme.outline,
                        modifier = Modifier.padding(top = 2.dp),
                    )
                } else {
                    // The viewer's words with their Twitch and 7TV/BTTV/FFZ emotes, as in a normal chat line.
                    val dark = MaterialTheme.colorScheme.isDark
                    val (text, inline) = remember(m, fontSize, dark, Cheers.version, GifPreviews.enabled, GifPreviews.chatGifs) { buildMessageText(m, fontSize, dark) }
                    Text(
                        text,
                        inlineContent = inline,
                        fontSize = fontSize,
                        lineHeight = fontSize * LINE_HEIGHT,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.padding(top = 2.dp),
                    )
                }
            }
        }
        DismissButton(line, decor)
    }
}

/** A follow, an ad break, what a moderator did, ...: these come often, so a small icon and plain words, no card. */
@Composable
private fun QuietEventRow(line: ChatEventLine, accent: Color, channel: String?, fontSize: TextUnit, mod: ChatModHooks?) {
    Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = Alignment.Top) {
        Icon(eventIcon(line.info.category), null, tint = accent, modifier = Modifier.padding(top = 2.dp, end = 6.dp).size(14.dp))
        Column(Modifier.weight(1f)) {
            val muted = MaterialTheme.colorScheme.onSurfaceVariant
            ChatLabel(if (channel != null) "$channel · ${line.text}" else line.text, fontSize, muted, maxLines = 4)
            // Someone's words (a held message, an unban request): as readable as chat.
            line.info.params["detail"]?.let { Text(it, fontSize = fontSize, lineHeight = fontSize * LINE_HEIGHT, maxLines = 6, overflow = TextOverflow.Ellipsis) }
            // Only while AutoMod still holds it: not once anyone decided, or it expired.
            val held = line.info.params[ModEventCards.HELD_MESSAGE]
            if (mod != null && held != null && held in mod.held.value) {
                HeldButtons { allow -> mod.onHeld(held, allow) }
            }
        }
    }
}

/** The ✕ of a card, where cards can be dismissed. */
@Composable
private fun DismissButton(line: ChatLine, decor: ChatDecor) {
    val dismiss = decor.onDismiss ?: return
    IconButton(onClick = { dismiss(line.key) }, modifier = Modifier.size(32.dp)) {
        Icon(Icons.Default.Close, stringResource(R.string.chat_dismiss), Modifier.size(16.dp), tint = MaterialTheme.colorScheme.outline)
    }
}

/** Twitch's own sentence, plus the numbers that matter when Twitch didn't put them in. */
@Composable
private fun headline(line: ChatEventLine): String {
    val p = line.info.params
    val name = line.info.displayName.ifBlank { line.info.login }
    return when (line.info.category) {
        NoticeCategory.WATCH_STREAK -> p["milestone"]?.toIntOrNull()?.let { n ->
            if (name.isNotBlank()) pluralStringResource(R.plurals.chat_watch_streak, n, name, n) else line.text
        } ?: line.text
        NoticeCategory.RAID -> p["viewers"]?.toIntOrNull()?.let { n ->
            pluralStringResource(R.plurals.chat_raid, n, p["raider"] ?: name, n)
        } ?: line.text
        NoticeCategory.SHOUTOUT -> if (name.isNotBlank() && ChannelEventCards.RECEIVED !in p) stringResource(R.string.chat_shoutout, name) else line.text
        else -> line.text
    }
}

@Composable
private fun eventAccent(line: ChatEventLine): Color {
    val scheme = MaterialTheme.colorScheme
    val info = line.info
    return when (info.category) {
        NoticeCategory.ANNOUNCEMENT -> NoticeKinds.announcementColor(info.params["color"])?.let { Color(it) } ?: scheme.primary
        NoticeCategory.SUB, NoticeCategory.RESUB, NoticeCategory.UPGRADE -> TwitchPurple
        NoticeCategory.GIFT, NoticeCategory.COMMUNITY_GIFT, NoticeCategory.PAY_IT_FORWARD -> Color(0xFFFF75E6)
        NoticeCategory.RAID, NoticeCategory.UNRAID -> Color(0xFFFFB31A)
        NoticeCategory.BITS_BADGE -> Color(0xFFB98CFF)
        NoticeCategory.CHARITY -> Color(0xFF00DB84)
        NoticeCategory.WATCH_STREAK -> Flame
        NoticeCategory.SHOUTOUT, NoticeCategory.HYPE_TRAIN -> TwitchPurple
        NoticeCategory.MODIVERSARY -> Color(0xFF00AD03) // the moderator badge's green
        NoticeCategory.GIFTED_DROPS -> Color(0xFFFF75E6)
        NoticeCategory.POLL, NoticeCategory.PREDICTION -> scheme.primary
        NoticeCategory.RAID_OUT -> Color(0xFFFFB31A)
        NoticeCategory.PIN, NoticeCategory.POINTS -> scheme.primary
        NoticeCategory.GOAL, NoticeCategory.REWARD -> scheme.tertiary
        NoticeCategory.FOLLOW -> Color(0xFFFF75E6)
        NoticeCategory.STREAM, NoticeCategory.EMOTES -> TwitchPurple
        NoticeCategory.AD_BREAK -> scheme.outline
        NoticeCategory.MODERATION -> Color(0xFF00AD03)
        NoticeCategory.OTHER -> runCatching { Color(info.color.toColorInt()) }.getOrDefault(scheme.tertiary)
    }
}

private fun eventIcon(category: NoticeCategory): ImageVector = when (category) {
    NoticeCategory.ANNOUNCEMENT -> Icons.Default.Campaign
    NoticeCategory.SUB, NoticeCategory.RESUB, NoticeCategory.UPGRADE -> Icons.Default.Star
    NoticeCategory.GIFT, NoticeCategory.COMMUNITY_GIFT, NoticeCategory.PAY_IT_FORWARD, NoticeCategory.GIFTED_DROPS -> Icons.Default.CardGiftcard
    NoticeCategory.RAID, NoticeCategory.UNRAID, NoticeCategory.RAID_OUT -> Icons.Default.Groups
    NoticeCategory.BITS_BADGE -> Icons.Default.Diamond
    NoticeCategory.CHARITY -> Icons.Default.VolunteerActivism
    NoticeCategory.WATCH_STREAK -> Icons.Default.LocalFireDepartment
    NoticeCategory.SHOUTOUT -> Icons.Default.Campaign
    NoticeCategory.MODIVERSARY -> Icons.Default.Shield
    NoticeCategory.POLL, NoticeCategory.PREDICTION -> Icons.Default.HowToVote
    NoticeCategory.HYPE_TRAIN -> Icons.Default.Train
    NoticeCategory.PIN -> Icons.Default.PushPin
    NoticeCategory.GOAL -> Icons.Default.Flag
    NoticeCategory.FOLLOW -> Icons.Default.Favorite
    NoticeCategory.AD_BREAK -> Icons.Default.Tv
    NoticeCategory.STREAM -> Icons.Default.LiveTv
    NoticeCategory.REWARD, NoticeCategory.POINTS -> Icons.Default.Stars
    NoticeCategory.EMOTES -> Icons.Default.EmojiEmotions
    NoticeCategory.MODERATION -> Icons.Default.Shield
    NoticeCategory.OTHER -> Icons.Default.Stars
}

/** What a redemption line says after the name: "Redeemed Hydrate", "Started an on-screen celebration (Kappa)", ... */
@Composable
fun redemptionText(kind: String?, title: String, emote: String?): String {
    val what = when (kind) {
        null -> return stringResource(R.string.chat_redeemed, title)
        StreamEvent.RedemptionAdded.CUSTOM_POWER_UP ->
            return if (title.isBlank()) stringResource(R.string.chat_used_power_up) else stringResource(R.string.chat_used, title)
        StreamEvent.RedemptionAdded.GOAL ->
            return if (title.isBlank()) stringResource(R.string.chat_goal) else stringResource(R.string.chat_goal_named, title)
        else -> powerUpText(kind, title)
    }
    return if (emote.isNullOrBlank()) what else "$what ($emote)"
}

/** What using one of Twitch's own power-ups is called; [title] (or the type itself) for one not known here. */
@Composable
private fun powerUpText(type: String, title: String = ""): String = when (type) {
    "SEND_HIGHLIGHTED_MESSAGE" -> stringResource(R.string.chat_power_up_highlight)
    "SINGLE_MESSAGE_BYPASS_SUB_MODE" -> stringResource(R.string.chat_power_up_sub_mode)
    "GIGANTIFY_AN_EMOTE" -> stringResource(R.string.chat_power_up_gigantify)
    "MESSAGE_EFFECT" -> stringResource(R.string.chat_power_up_effect)
    "CELEBRATION", "ON_SCREEN_CELEBRATION" -> stringResource(R.string.chat_power_up_celebration)
    "RANDOM_SUB_EMOTE_UNLOCK" -> stringResource(R.string.chat_power_up_random_emote)
    "CHOSEN_SUB_EMOTE_UNLOCK" -> stringResource(R.string.chat_power_up_chosen_emote)
    "CHOSEN_MODIFIED_SUB_EMOTE_UNLOCK" -> stringResource(R.string.chat_power_up_modified_emote)
    else -> title.ifBlank { type.lowercase().replace('_', ' ').replaceFirstChar { it.uppercase() } }
}

/** A redemption or power-up that came without a chat message, stacked ×N when repeated. */
@Composable
fun RedemptionRow(line: ChatRedemptionLine, fontSize: TextUnit, decor: ChatDecor) {
    // Bought with Bits: Twitch's Bits diamond and purple, never the points star (as over messages: PowerUpHeader).
    val inBits = line.kind == StreamEvent.RedemptionAdded.CUSTOM_POWER_UP || line.kind in ChannelPoints.BITS_POWER_UP_TYPES
    val accent = if (inBits) twitchPurpleText else MaterialTheme.colorScheme.tertiary
    val price = if (inBits) {
        (line.bits ?: line.kind?.let { decor.powerUpPrices[it]?.bits } ?: decor.rewards[line.rewardId]?.bits)
            ?.let { stringResource(R.string.chat_price_bits, compactCount(it)) }
    } else {
        line.cost.takeIf { it > 0 }?.let { stringResource(R.string.chat_price_points, compactCount(it)) }
    }
    Row(
        Modifier.fillMaxWidth().padding(vertical = 3.dp).clip(RoundedCornerShape(10.dp)).background(accent.copy(alpha = 0.14f)),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(if (inBits) Icons.Default.Diamond else Icons.Default.Stars, null, tint = accent, modifier = Modifier.padding(start = 8.dp).size(18.dp))
        Column(Modifier.weight(1f).padding(horizontal = 8.dp, vertical = 6.dp)) {
            Text(
                buildAnnotatedString {
                    withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(line.userName) }
                    append(" · ")
                    append(redemptionText(line.kind, line.rewardTitle, line.emote))
                    if (price != null) append(" · $price")
                    if (line.count > 1) withStyle(SpanStyle(fontWeight = FontWeight.Bold, color = accent)) { append("  ×${line.count}") }
                },
                fontSize = fontSize,
                lineHeight = fontSize * LINE_HEIGHT,
            )
            if (line.input.isNotBlank()) Text(line.input, fontSize = fontSize, lineHeight = fontSize * LINE_HEIGHT)
        }
        DismissButton(line, decor)
    }
}

/** The small "Redeemed X" line over a message that redeemed a channel point reward. */
@Composable
fun RedemptionHeader(m: ChatMessage, count: Int, decor: ChatDecor, fontSize: TextUnit) {
    val label = m.rewardId?.let { decor.rewards[it] }
    val cost = label?.bits?.let { stringResource(R.string.chat_price_bits, compactCount(it)) }
        ?: label?.cost?.let { stringResource(R.string.chat_price_points, compactCount(it)) }
    ChatLabel(
        buildAnnotatedString {
            append(if (label != null) stringResource(R.string.chat_redeemed, label.title) else stringResource(R.string.chat_redeemed_reward))
            if (cost != null) append(" · $cost")
            if (count > 1) withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append("  ×$count") }
        },
        fontSize, MaterialTheme.colorScheme.tertiary,
    )
}

/** The small "Highlighted their message · 150 points" line over a message sent with a power-up. */
@Composable
fun PowerUpHeader(type: String, m: ChatMessage, decor: ChatDecor, fontSize: TextUnit) {
    val what = powerUpText(type)
    val price = powerUpPrice(type, m.bits, decor.powerUpPrices)
    // Bought with Bits: Twitch's Bits diamond, never the points star (even when the price isn't known).
    val bits = type in ChannelPoints.BITS_POWER_UP_TYPES || price?.bits != null
    val amount = (if (bits) price?.bits else price?.points)?.let { compactCount(it) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        ChatLabel("$what · ", fontSize, MaterialTheme.colorScheme.tertiary)
        Icon(
            if (bits) Icons.Default.Diamond else Icons.Default.Stars,
            stringResource(if (bits) R.string.chat_bits else R.string.chat_points),
            Modifier.size(with(LocalDensity.current) { (fontSize * LABEL_SIZE).toDp() }),
            tint = if (bits) twitchPurpleText else MaterialTheme.colorScheme.tertiary,
        )
        if (amount != null) ChatLabel(" $amount", fontSize, MaterialTheme.colorScheme.tertiary)
    }
}

/**
 * A message's whole text: time and channel marker (see [chatPrefix]), then [buildChatText] with the badges of
 * its own channel and the look from Settings › Chat.
 */
@Composable
fun chatLineText(
    line: ChatLine.Message,
    badges: Map<String, String>,
    fontSize: TextUnit,
    dark: Boolean,
    nameColor: Color,
    muted: Color,
    decor: ChatDecor,
    revealed: Boolean,
    deletedStyle: DeletedStyle = decor.prefs.deleted,
): Pair<AnnotatedString, Map<String, InlineTextContent>> {
    val m = line.message
    val context = LocalContext.current
    val placeholder = stringResource(R.string.chat_deleted_placeholder)
    val note = stringResource(R.string.chat_deleted_note)
    val look = ChatTextLook(
        badgeScale = decor.prefs.badgeScale,
        showBadge = decor::showBadge,
        deleted = deletedStyle,
        revealed = revealed,
        deletedPlaceholder = placeholder,
        deletedNote = note,
        canBlur = canBlur,
        stv = stvLook(rememberChatCosmetics(), m.userId, nameColor, LocalDensity.current.density, dark, decor::showBadge),
        meStyle = decor.prefs.meStyle,
        pronouns = app.ultraviolet.chat.chatPronounsOf(m.login),
    )
    val ownBadges = decor.badgesFor(m, badges)
    // Rebuilt only when something it draws changes (7TV state is read above, outside, so changes still show).
    // Cheers.version: lines drawn before the channel's cheers arrived redraw with the images. GifPreviews: the settings.
    val (text, inline) = remember(line, ownBadges, fontSize, dark, nameColor, muted, look, Cheers.version, GifPreviews.enabled, GifPreviews.chatGifs) {
        buildChatText(line, ownBadges, fontSize, dark, nameColor, muted, look)
    }
    requestUnknownChannel(m, decor) // every composition, as before: a failed lookup is retried
    // Settings are read here (live); the formatter is the same object while they don't change.
    val timeFormat = chatTimeFormatter(context, decor.prefs.timestamps)
    return remember(line, text, inline, timeFormat, decor, fontSize, muted) {
        // The time is off by default: don't work out when the message was sent just to show nothing.
        val time = timeFormat?.format(Instant.ofEpochMilli(m.sentAtMillis()))
        val prefix = chatPrefix(m, time, decor, fontSize, muted)
        if (prefix == null) text to inline else (prefix.first + text) to (inline + prefix.second)
    }
}

/** A thin bar in the channel's colour at the start of a multi-view chat line. */
fun Modifier.channelStripe(decor: ChatDecor, channelId: String?): Modifier {
    if (!decor.markAllChannels || channelId == null) return this
    val color = decor.channels[channelId]?.color?.takeIf { it.isSpecified } ?: return this
    return this.drawBehind { drawRect(color, size = Size(3.dp.toPx(), size.height)) }.padding(start = 6.dp)
}

/**
 * The text of a message. A deleted one shown blurred is drawn twice in the same place: everything but the deleted
 * words sharp, the deleted words blurred on top (Android 12+).
 */
@Composable
fun ChatLineBody(
    text: AnnotatedString,
    inline: Map<String, InlineTextContent>,
    fontSize: TextUnit,
    onTextLayout: (TextLayoutResult) -> Unit,
    modifier: Modifier = Modifier,
) {
    val lineHeight = fontSize * LINE_HEIGHT
    val laidOut: (TextLayoutResult) -> Unit = { placeNamePaints(it); onTextLayout(it) } // 7TV paints: NamePaints.kt
    val split = if (canBlur) remember(text) { splitForBlur(text) } else null
    if (split == null) {
        Text(text, inlineContent = inline, fontSize = fontSize, lineHeight = lineHeight, onTextLayout = laidOut, modifier = modifier)
        return
    }
    Box(modifier) {
        Text(split.first, inlineContent = inline, fontSize = fontSize, lineHeight = lineHeight, onTextLayout = laidOut)
        Text(split.second, fontSize = fontSize, lineHeight = lineHeight, modifier = Modifier.blur(5.dp, BlurredEdgeTreatment.Unbounded))
    }
}

/** [value] with [text] put in at the cursor (a mention), within [max] characters. */
fun insertText(value: androidx.compose.ui.text.input.TextFieldValue, text: String, max: Int): androidx.compose.ui.text.input.TextFieldValue {
    val start = value.selection.min
    val before = value.text.substring(0, start)
    val spacer = if (before.isNotEmpty() && !before.last().isWhitespace()) " " else ""
    val merged = (before + spacer + text + value.text.substring(value.selection.max)).take(max)
    val cursor = (start + spacer.length + text.length).coerceAtMost(merged.length)
    return androidx.compose.ui.text.input.TextFieldValue(merged, androidx.compose.ui.text.TextRange(cursor))
}

/**
 * What everyone can do with a message, in its long-press menu: answering first, then copying, then who wrote it. When it
 * was sent is on top.
 */
@Composable
fun MessageMenuExtras(m: ChatMessage, onDismiss: () -> Unit, onReply: ((ChatMessage) -> Unit)?, decor: ChatDecor, showUserCard: Boolean) {
    val copy = rememberCopy()
    AppMenuItem(
        text = { Text(formatFullTime(LocalContext.current, m.sentAtMillis()), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.outline) },
        onClick = {},
        enabled = false,
    )
    // Only where one can write: not for guests, nor in a past video's chat.
    onReply?.let { reply -> MenuEntry(R.string.chat_reply, Icons.AutoMirrored.Filled.Reply) { onDismiss(); reply(m) } }
    decor.onMention?.let { mention -> MenuEntry(R.string.chat_mention, Icons.Default.AlternateEmail) { onDismiss(); mention(m) } }
    MenuEntry(R.string.chat_copy, Icons.Default.ContentCopy) { onDismiss(); copy(m.displayName, m.text) }
    MenuEntry(R.string.chat_copy_name, Icons.Default.Person) { onDismiss(); copy(m.login, m.login) }
    if (m.text.isNotBlank()) {
        val context = LocalContext.current
        MenuEntry(R.string.translate_message, Icons.Default.Translate) {
            onDismiss()
            app.ultraviolet.ui.chat.TranslateText.open(context, m.text)
        }
    }
    if (showUserCard) {
        decor.onUser?.let { open ->
            MenuEntry(R.string.chat_user_card, Icons.Default.AccountBox) { onDismiss(); open(m) }
        }
    }
}
