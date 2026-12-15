package app.ultraviolet.emotes

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.foundation.text.appendInlineContent
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.Placeholder
import androidx.compose.ui.text.PlaceholderVerticalAlign
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.sp
import app.ultraviolet.twitch.catching
import app.ultraviolet.twitch.emotes.GifLink
import app.ultraviolet.twitch.emotes.GifLinks
import app.ultraviolet.twitch.orElse
import app.ultraviolet.ui.common.Browser
import coil3.compose.AsyncImage
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CancellationException
import okhttp3.OkHttpClient
import java.util.concurrent.ConcurrentHashMap

/**
 * Optional previews of GIF links in chat (Settings, off by default). When off, nothing about a link is fetched.
 * [enabled] is snapshot state, so chat rows redraw when the setting changes; ChatEmotes keeps it in sync.
 */
object GifPreviews {
    var enabled by mutableStateOf(false)

    /** Tenor page -> preview image ("" = Tenor had none), for the app's run. */
    internal val tenor = ConcurrentHashMap<String, String>()
}

/**
 * Appends a preview of the first GIF link in [text] (if previews are on and there is one) on a line of its own,
 * [fontSize] × 5 high. Tap it to open the link in the browser.
 */
fun AnnotatedString.Builder.appendGifPreview(text: String, fontSize: TextUnit, inline: MutableMap<String, InlineTextContent>) {
    if (!GifPreviews.enabled) return
    val link = GifLinks.find(text).firstOrNull() ?: return
    val key = "gif:${link.link}"
    append('\n')
    appendInlineContent(key, link.link)
    inline.getOrPut(key) {
        val height = (fontSize.value * PREVIEW_LINES).sp
        InlineTextContent(Placeholder((height.value * 1.6f).sp, height, PlaceholderVerticalAlign.TextBottom)) { GifPreview(link) }
    }
}

private const val PREVIEW_LINES = 5f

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
        val found = catching {
            // The animated GIF from the page's metadata; Tenor's oEmbed still picture if the page has none.
            val gif = try {
                GifLinks.tenorGif(http, link.link)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
            gif ?: GifLinks.tenorImage(http, link.link)
        }.orElse { _ ->
            null
        }
        GifPreviews.tenor[link.link] = found.orEmpty()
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
