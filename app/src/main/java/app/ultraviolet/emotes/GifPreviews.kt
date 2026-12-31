package app.ultraviolet.emotes

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.foundation.text.appendInlineContent
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.ParagraphStyle
import androidx.compose.ui.text.Placeholder
import androidx.compose.ui.text.PlaceholderVerticalAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.sp
import app.ultraviolet.twitch.catching
import app.ultraviolet.twitch.chat.Fragment
import app.ultraviolet.twitch.emotes.GifLink
import app.ultraviolet.twitch.emotes.GifLinks
import app.ultraviolet.ui.common.Browser
import coil3.compose.AsyncImage
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import okhttp3.OkHttpClient
import java.util.concurrent.ConcurrentHashMap

/**
 * GIFs in chat: optional previews of links to them ([enabled]; Settings, off by default: when off, nothing about a link is
 * fetched) and the ones sent with Twitch's own picker ([chatGifs], on by default). Both are snapshot state, so chat rows
 * redraw when a setting changes; ChatEmotes keeps them in sync.
 */
object GifPreviews {
    var enabled by mutableStateOf(false)
    var chatGifs by mutableStateOf(true)

    /** Tenor page -> preview image ("" = Tenor had none), for the app's run. */
    internal val tenor = ConcurrentHashMap<String, String>()
}

/**
 * Appends the inline picture [key] ([alt] in words) on a line of its own, [height] high. Chat's text has a fixed line
 * height, and a taller picture on such a line covers the lines above it: this makes it a paragraph with its own, which
 * starts and ends the line by itself (a line break next to it would add an empty line).
 */
fun AnnotatedString.Builder.appendOnOwnLine(key: String, alt: String, height: TextUnit) {
    withStyle(ParagraphStyle(lineHeight = height)) { appendInlineContent(key, alt) }
}

/**
 * Appends a preview of the first GIF link in [text] (if previews are on and there is one) on a line of its own,
 * [fontSize] × 5 high. Tap it to open the link in the browser.
 */
fun AnnotatedString.Builder.appendGifPreview(text: String, fontSize: TextUnit, inline: MutableMap<String, InlineTextContent>) {
    if (!GifPreviews.enabled) return
    val link = GifLinks.find(text).firstOrNull() ?: return
    appendGif("gif:${link.link}", link.link, (fontSize.value * PREVIEW_LINES).sp, inline) { GifPreview(link) }
}

/**
 * [gif] on a line of its own, [fontSize] × 7 high; false when they are switched off (the caller writes its title).
 */
fun AnnotatedString.Builder.appendChatGif(gif: Fragment.Gif, fontSize: TextUnit, inline: MutableMap<String, InlineTextContent>): Boolean {
    if (!GifPreviews.chatGifs) return false
    appendGif("chatgif:${gif.url}", gif.text.ifEmpty { "GIF" }, (fontSize.value * CHAT_GIF_LINES).sp, inline) { ChatGif(gif) }
    return true
}

private fun AnnotatedString.Builder.appendGif(key: String, alt: String, height: TextUnit, inline: MutableMap<String, InlineTextContent>, picture: @Composable () -> Unit) {
    appendOnOwnLine(key, alt, height)
    inline.getOrPut(key) {
        InlineTextContent(Placeholder((height.value * 1.6f).sp, height, PlaceholderVerticalAlign.TextBottom)) { picture() }
    }
}

private const val PREVIEW_LINES = 5f
private const val CHAT_GIF_LINES = 7f

/** The GIF at the start of its box, whatever its shape (Twitch doesn't say); its title if it can't be loaded. */
@Composable
private fun ChatGif(gif: Fragment.Gif) {
    var loading by remember(gif.url) { mutableStateOf(true) }
    var failed by remember(gif.url) { mutableStateOf(false) }
    val background = if (loading) MaterialTheme.colorScheme.surfaceContainerHighest else Color.Transparent
    Box(Modifier.fillMaxSize().clip(RoundedCornerShape(6)).background(background), contentAlignment = Alignment.CenterStart) {
        if (failed) {
            Text(gif.text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.outline, overflow = TextOverflow.Ellipsis)
        } else {
            AsyncImage(
                gif.url, gif.text, Modifier.fillMaxSize(),
                onSuccess = { loading = false },
                onError = { loading = false; failed = true },
                alignment = Alignment.CenterStart,
                contentScale = ContentScale.Fit,
            )
        }
    }
}

@EntryPoint
@InstallIn(SingletonComponent::class)
interface GifPreviewEntryPoint {
    fun http(): OkHttpClient
}

@Composable
private fun GifPreview(link: GifLink) {
    val context = LocalContext.current
    val image by produceState(link.image ?: GifPreviews.tenor[link.link]?.ifEmpty { null }, link) {
        if (value != null || !link.needsLookup || GifPreviews.tenor.containsKey(link.link)) return@produceState
        val http = EntryPointAccessors.fromApplication(context.applicationContext, GifPreviewEntryPoint::class.java).http()
        // The animated GIF from the page's metadata; Tenor's oEmbed still picture if the page has none.
        val gif = catching { GifLinks.tenorGif(http, link.link) }
        val still = if (gif.getOrNull() == null) catching { GifLinks.tenorImage(http, link.link) } else null
        val found = gif.getOrNull() ?: still?.getOrNull()
        // "None" is kept only when Tenor said so: without a network it is asked again the next time.
        if (found != null || (gif.isSuccess && still?.isSuccess == true)) GifPreviews.tenor[link.link] = found.orEmpty()
        value = found
    }
    Box(
        Modifier.fillMaxSize()
            .clip(RoundedCornerShape(6))
            .background(MaterialTheme.colorScheme.surfaceContainerHighest)
            .onQuickTap(link.link) { Browser.open(context, link.link) },
        contentAlignment = Alignment.Center,
    ) {
        image?.let { AsyncImage(it, link.link, Modifier.fillMaxSize(), contentScale = ContentScale.Fit) }
    }
}
