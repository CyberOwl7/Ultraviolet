package app.ultraviolet.ui.channel

import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.foundation.text.appendInlineContent
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.Placeholder
import androidx.compose.ui.text.PlaceholderVerticalAlign
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.sp
import androidx.core.graphics.toColorInt
import app.ultraviolet.emotes.Cheers
import app.ultraviolet.emotes.EmoteTap
import app.ultraviolet.emotes.EmoteTaps
import app.ultraviolet.emotes.animatesWebp
import app.ultraviolet.emotes.appendGifPreview
import app.ultraviolet.emotes.emoteScale
import app.ultraviolet.emotes.onQuickTap
import app.ultraviolet.twitch.chat.ChatMessage
import app.ultraviolet.twitch.chat.Fragment
import app.ultraviolet.ui.common.ChatLinks
import coil3.compose.AsyncImage
import kotlin.math.cbrt

/**
 * The text of one chat message: badges, name, and the message with emotes as inline images. Kept apart from
 * ChatList.kt (row layout and interactions) so emote work and moderation work touch different files.
 */
fun buildChatText(
    line: ChatLine.Message,
    badges: Map<String, String>,
    fontSize: TextUnit,
    dark: Boolean,
    nameColor: Color,
    muted: Color,
    look: ChatTextLook = ChatTextLook(),
): Pair<AnnotatedString, Map<String, InlineTextContent>> {
    val m = line.message
    val emoteSize = (fontSize.value * 2).sp
    val badgeSize = (fontSize.value * 1.3f * look.badgeScale).sp
    val inline = HashMap<String, InlineTextContent>()
    // Tapping an emote opens its info sheet; it was sent in this room (Shared Chat: the source channel).
    val roomId = m.sourceChannelId ?: m.channelId
    val text = buildAnnotatedString {
        m.shownBadges.forEach { b ->
            if (!look.showBadge(b.setId)) return@forEach
            val url = badges["${b.setId}/${b.id}"] ?: return@forEach
            val key = "b:${b.setId}/${b.id}"
            pushStringAnnotation(BADGE_TAG, "${b.setId}/${b.id}")
            appendInlineContent(key, "[${b.setId}]")
            pop()
            append(' ')
            inline.getOrPut(key) {
                InlineTextContent(Placeholder(badgeSize, badgeSize, PlaceholderVerticalAlign.Center)) {
                    AsyncImage(url, b.setId, Modifier.fillMaxSize())
                }
            }
        }
        look.stv?.badge?.let { appendStvBadge(it, badgeSize, inline) }
        look.pronouns?.let { p ->
            withStyle(SpanStyle(color = muted, fontSize = (fontSize.value * 0.8f).sp)) { append(p) }
            append(' ')
        }
        withStyle(nameStyle(nameColor, look.stv?.paint)) { append(m.displayName) }
        // A /me message has no colon after the name (as on Twitch).
        append(if (m.action) " " else ": ")
        if (line.deleted && appendDeleted(m.text, look, muted)) return@buildAnnotatedString
        if (m.action) {
            withStyle(look.meStyle.span(nameColor)) { appendFragments(m, emoteSize, dark, roomId, inline) }
        } else {
            appendFragments(m, emoteSize, dark, roomId, inline)
        }
        appendGifPreview(m.text, fontSize, inline)
    }
    return text to inline
}

/**
 * Just the words of [m] with its emotes as inline images (no badges or name): the viewer's own message on a sub,
 * announcement, watch streak or other event card.
 */
fun buildMessageText(m: ChatMessage, fontSize: TextUnit, dark: Boolean): Pair<AnnotatedString, Map<String, InlineTextContent>> {
    val inline = HashMap<String, InlineTextContent>()
    val text = buildAnnotatedString {
        appendFragments(m, (fontSize.value * 2).sp, dark, m.sourceChannelId ?: m.channelId, inline)
        appendGifPreview(m.text, fontSize, inline)
    }
    return text to inline
}

/** [m]'s fragments: text, mentions, cheers, and emotes (zero-width ones stacked on the one before) as inline images. */
private fun AnnotatedString.Builder.appendFragments(
    m: ChatMessage,
    emoteSize: TextUnit,
    dark: Boolean,
    roomId: String,
    inline: MutableMap<String, InlineTextContent>,
) {
    // Spaced as on Twitch's website: no double gaps from repeated spaces or bots' invisible filler (ChatSpacing).
    val fragments = ChatSpacing.forDisplay(m.fragments)
    var i = 0
    while (i < fragments.size) {
        val f = fragments[i]
        val base = f.emoteImage(dark)
        if (base != null) {
            // Zero-width emotes after this one (with only whitespace between) are drawn on top of it.
            val layers = mutableListOf(base)
            var next = i + 1
            while (next + 1 < fragments.size && fragments[next].text.isBlank() && fragments[next + 1].isZeroWidth()) {
                layers += fragments[next + 1].emoteImage(dark)!!
                next += 2
            }
            val key = layers.joinToString("+", prefix = "e:") { it.key }
            appendInlineContent(key, fragments.subList(i, next).joinToString("") { it.text })
            inline.getOrPut(key) {
                val aspect = layers.maxOf { it.aspectRatio }
                InlineTextContent(Placeholder(emoteSize * aspect, emoteSize, PlaceholderVerticalAlign.Center)) {
                    EmoteStack(layers, roomId)
                }
            }
            i = next
            continue
        }
        if ((f is Fragment.Mention || f is Fragment.Text) && !(m.bits > 0 && Cheers.loaded)) {
            // Text and mentions in a row, drawn as one: Twitch sends "youtube.com/@ShorkSeven" as a text piece and a
            // mention, and drawn apart the link stopped at the "@". Not with Bits (cheer words, below).
            var end = i
            while (end < fragments.size && (fragments[end] is Fragment.Mention || fragments[end] is Fragment.Text)) end++
            appendTextRun(fragments.subList(i, end), dark)
            i = end
            continue
        }
        when (f) {
            is Fragment.Mention -> withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(f.text) }
            is Fragment.Cheermote -> if (!appendCheer(f.prefix, f.bits, roomId, emoteSize, dark, inline)) {
                withStyle(SpanStyle(fontWeight = FontWeight.Bold, color = CHEER_TEXT)) { append(f.text) }
            }
            // Anonymous chat doesn't mark cheers: words like "Cheer100" in a message with Bits, matched by name.
            is Fragment.Text -> if (m.bits > 0 && Cheers.loaded) appendTextWithCheers(f.text, roomId, emoteSize, dark, inline) else appendLinked(f.text, dark)
            else -> appendLinked(f.text, dark)
        }
        i++
    }
}

/** [run] (text and mentions) as one text: its links tappable across the pieces, mentions in bold outside links. */
private fun AnnotatedString.Builder.appendTextRun(run: List<Fragment>, dark: Boolean) {
    if (run.none { it is Fragment.Mention }) {
        run.forEach { appendLinked(it.text, dark) }
        return
    }
    val text = run.joinToString("") { it.text }
    val mentions = buildList {
        var at = 0
        run.forEach { f ->
            if (f is Fragment.Mention) add(at until at + f.text.length)
            at += f.text.length
        }
    }
    val style = TextLinkStyles(SpanStyle(color = if (dark) LINK_ON_DARK else LINK_ON_LIGHT))
    var at = 0
    for (link in ChatLinks.find(text)) {
        appendWithMentions(text, at, link.start, mentions)
        withLink(LinkAnnotation.Url(link.url, style)) { append(text.substring(link.start, link.end)) }
        at = link.end
    }
    appendWithMentions(text, at, text.length, mentions)
}

/** [text] from [from] until [to], the parts in [mentions] (in order) in bold. */
private fun AnnotatedString.Builder.appendWithMentions(text: String, from: Int, to: Int, mentions: List<IntRange>) {
    var at = from
    for (r in mentions) {
        val start = maxOf(r.first, at)
        val end = minOf(r.last + 1, to)
        if (start >= end) continue
        append(text.substring(at, start))
        withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(text.substring(start, end)) }
        at = end
    }
    if (at < to) append(text.substring(at, to))
}

private val CHEER_TEXT = Color(0xFFB98CFF)
/** A cheer word: letters (a prefix) then the amount, a word on its own ("Cheer100", "uni5000"). */
private val CHEER_WORD = Regex("""(?<!\S)([A-Za-z]+)(\d+)(?!\S)""")

/**
 * A cheer as Twitch shows it: the tier's (animated) image, then the amount in the tier's colour ("100" in purple).
 * False when the cheer or its tier isn't known (the caller writes it as text). The image's text is the prefix, so a
 * copied message still reads "Cheer100".
 */
private fun AnnotatedString.Builder.appendCheer(
    prefix: String,
    bits: Int,
    roomId: String,
    emoteSize: TextUnit,
    dark: Boolean,
    inline: MutableMap<String, InlineTextContent>,
): Boolean {
    val cheer = Cheers.find(roomId, prefix) ?: return false
    val tier = cheer.tierFor(bits) ?: return false
    if (tier.url(dark) == null) return false
    val key = "c:${cheer.prefix.lowercase()}:${tier.minBits}:$dark"
    appendInlineContent(key, prefix)
    inline.getOrPut(key) {
        InlineTextContent(Placeholder(emoteSize, emoteSize, PlaceholderVerticalAlign.Center)) {
            BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                val scale = emoteScale(with(LocalDensity.current) { maxHeight.toPx() })
                AsyncImage(tier.url(dark, animated = true, scale = scale), cheer.prefix, Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
            }
        }
    }
    val color = runCatching { Color(tier.color.toColorInt()) }.getOrDefault(CHEER_TEXT)
    withStyle(SpanStyle(fontWeight = FontWeight.Bold, color = color)) { append(bits.toString()) }
    return true
}

/** [text] with its cheer words drawn as cheers ([appendCheer]) and the rest as usual (links included). */
private fun AnnotatedString.Builder.appendTextWithCheers(
    text: String,
    roomId: String,
    emoteSize: TextUnit,
    dark: Boolean,
    inline: MutableMap<String, InlineTextContent>,
) {
    var at = 0
    for (match in CHEER_WORD.findAll(text)) {
        val bits = match.groupValues[2].toIntOrNull() ?: continue
        if (Cheers.find(roomId, match.groupValues[1]) == null) continue
        appendLinked(text.substring(at, match.range.first), dark)
        if (!appendCheer(match.groupValues[1], bits, roomId, emoteSize, dark, inline)) append(match.value)
        at = match.range.last + 1
    }
    appendLinked(text.substring(at), dark)
}

/**
 * [text] with its links tappable (see ChatLinks: a Twitch channel opens in the app, anything else in the browser or
 * the app that handles it). They open through LocalUriHandler, which AppNav sets to ChatLinks.Handler. A tap on a
 * link doesn't also count as a tap on the chat line; a long press still opens the message menu.
 */
private fun AnnotatedString.Builder.appendLinked(text: String, dark: Boolean) {
    val links = ChatLinks.find(text)
    if (links.isEmpty()) {
        append(text)
        return
    }
    val style = TextLinkStyles(SpanStyle(color = if (dark) LINK_ON_DARK else LINK_ON_LIGHT)) // colour only, as on Twitch's website
    var at = 0
    for (link in links) {
        append(text.substring(at, link.start))
        withLink(LinkAnnotation.Url(link.url, style)) { append(text.substring(link.start, link.end)) }
        at = link.end
    }
    append(text.substring(at))
}

private val LINK_ON_DARK = Color(0xFF8AB4F8)
private val LINK_ON_LIGHT = Color(0xFF1A63D8)

/** One emote image inside a chat line: a Twitch emote or a 7TV/BTTV/FFZ one. [url] takes the scale (1..3). */
private class EmoteImage(val key: String, val name: String, val aspectRatio: Float, val fragment: Fragment, val url: (Int) -> String)

private fun Fragment.emoteImage(dark: Boolean): EmoteImage? = when (this) {
    is Fragment.Emote -> EmoteImage("t:$id", text, 1f, this) { scale -> url(dark, "$scale.0") }
    is Fragment.ThirdPartyEmote -> EmoteImage("${emote.provider.name}:${emote.id}", text, emote.aspectRatio, this) { scale ->
        emote.url(scale, gif = !animatesWebp)
    }
    else -> null
}

private fun Fragment.isZeroWidth() = this is Fragment.ThirdPartyEmote && emote.zeroWidth

/**
 * The emote and any zero-width emotes on top of it, each centered and keeping its aspect ratio in the placeholder
 * (which is as wide as the widest of them). The image size follows the screen density, so sharp but not wasteful.
 * A tap shows the (bottom) emote's info sheet; a long-press still opens the message menu.
 */
@Composable
private fun EmoteStack(layers: List<EmoteImage>, roomId: String) {
    val tapKey = layers.joinToString("+") { it.key } + "@" + roomId
    val tap = Modifier.onQuickTap(tapKey) { EmoteTaps.emoteOf(layers.first().fragment)?.let { EmoteTaps.tap(EmoteTap(it, roomId)) } }
    BoxWithConstraints(Modifier.fillMaxSize().then(tap), contentAlignment = Alignment.Center) {
        val scale = emoteScale(with(LocalDensity.current) { maxHeight.toPx() })
        layers.forEach { layer ->
            AsyncImage(layer.url(scale), layer.name, Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
        }
    }
}

/** The lightest a name may be on a light theme: a contrast of about 4.5 to white. */
private const val LIGHT_NAME_LUMINANCE = 0.18f

private val fallbackColors = listOf(
    Color(0xFFFF4A80), Color(0xFF00C8AF), Color(0xFF5CB3FF), Color(0xFFFFB31A), Color(0xFFB98CFF),
    Color(0xFF7CDA56), Color(0xFFFF7A3D), Color(0xFF3DDBFF),
)

/** The user's chosen name color, brightened (dark theme) or darkened (light theme) until it's readable. */
fun readableNameColor(hex: String, userId: String, dark: Boolean): Color {
    // Most chatters never pick a colour (""): skip the parse, whose exception would be thrown for each of their rows.
    val base = hex.takeIf { it.isNotEmpty() }?.let { runCatching { Color(it.toColorInt()) }.getOrNull() }
        ?: fallbackColors[(userId.hashCode() and Int.MAX_VALUE) % fallbackColors.size]
    val l = base.luminance()
    return when {
        dark && l < 0.25f -> lerp(base, Color.White, 0.45f)
        // Darkened just as far as it takes to stand out from a white background (the blend to black goes by the cube).
        !dark && l > LIGHT_NAME_LUMINANCE -> lerp(base, Color.Black, 1f - cbrt(LIGHT_NAME_LUMINANCE / l))
        else -> base
    }
}
