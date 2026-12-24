package app.ultraviolet.twitch.emotes

import app.ultraviolet.twitch.TwitchJson
import app.ultraviolet.twitch.await
import app.ultraviolet.twitch.parsing
import app.ultraviolet.twitch.text
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * A link in a chat message that can be previewed as an image: [image] is the picture to show, or null when it has to
 * be looked up first ([needsLookup], Tenor's page links). Tapping the preview opens [link].
 */
data class GifLink(val link: String, val image: String?) {
    val needsLookup: Boolean get() = image == null
}

/**
 * Finds GIF links for chat's optional previews (off by default; nothing is fetched unless the user turns them on):
 * direct links to `.gif` images (any https site), Giphy pages and media links, Tenor media links and Tenor pages.
 */
object GifLinks {
    private val URL = Regex("""https?://[^\s<>"]+""", RegexOption.IGNORE_CASE)

    /** The previewable links in [text], at most [max]. */
    fun find(text: String, max: Int = 1): List<GifLink> {
        if (!text.contains("://")) return emptyList()
        return URL.findAll(text).mapNotNull { parse(it.value.trimEnd('.', ',', ')', '!', '?')) }.take(max).toList()
    }

    /** [link] as a [GifLink], or null when it isn't one. */
    fun parse(link: String): GifLink? {
        val url = link.toHttpUrlOrNull() ?: return null
        if (url.scheme != "https") return null // the app only loads images over https
        val host = url.host.lowercase()
        val segments = url.pathSegments.filter { it.isNotEmpty() }
        val path = url.encodedPath.lowercase()
        return when {
            // giphy.com/gifs/some-title-<id> (or just /gifs/<id>): the GIF itself lives at i.giphy.com/<id>.gif.
            (host == "giphy.com" || host == "www.giphy.com") && segments.size >= 2 && segments[0] == "gifs" -> {
                val id = segments[1].substringAfterLast('-')
                if (id.matches(GIPHY_ID)) GifLink(link, "https://i.giphy.com/$id.gif") else null
            }
            // tenor.com/view/... and tenor.com/<lang>/view/...: only Tenor knows the media URL (see tenorImage).
            (host == "tenor.com" || host == "www.tenor.com") && "view" in segments.take(2) -> GifLink(link, null)
            path.endsWith(".gif") || (host.endsWith("giphy.com") && path.endsWith(".webp")) -> GifLink(link, link)
            else -> null
        }
    }

    /**
     * The preview image of a Tenor page link, from Tenor's public oEmbed endpoint (`thumbnail_url`, a still
     * picture: oEmbed has no GIF URL). Null when Tenor doesn't answer with one.
     */
    suspend fun tenorImage(http: OkHttpClient, pageLink: String, oembed: HttpUrl = "https://tenor.com/oembed".toHttpUrl()): String? {
        val url = oembed.newBuilder().addQueryParameter("url", pageLink).build()
        val body = http.newCall(Request.Builder().url(url).build()).await { if (it.isSuccessful) it.body.text() else null } ?: return null
        val thumb = runCatching { TwitchJson.decodeFromString<OEmbed>(body).thumbnailUrl }.getOrNull()
        return thumb?.takeIf { it.startsWith("https://") }
    }

    /**
     * The animated GIF of a Tenor page link. Tenor's page states it in its HTML head as
     * `<meta property="og:image" content="https://media1.tenor.com/m/…/name.gif">` (with `og:image:type`
     * `image/gif`; also `twitter:image`). Checked against real pages on 2026-11-26 (e.g. `/view/funny-cat-gif-…`:
     * og:image → a 361×498 GIF of 77 KB, the same with okhttp's and a phone browser's user agent). Only the head is
     * read (at most [MAX_HEAD_BYTES]) and only a `.gif` on a `*.tenor.com` host over https is accepted. Null when the
     * page isn't a tenor.com page or has no GIF; [tenorImage] (a still) is the fallback. [fetchUrl] is for tests.
     */
    suspend fun tenorGif(http: OkHttpClient, pageLink: String, fetchUrl: HttpUrl? = null): String? {
        val page = pageLink.toHttpUrlOrNull()
            ?.takeIf { it.scheme == "https" && it.host.lowercase().let { h -> h == "tenor.com" || h == "www.tenor.com" } }
            ?: return null
        val request = Request.Builder().url(fetchUrl ?: page).header("Accept", "text/html").build()
        val head = http.newCall(request).await { response ->
            if (!response.isSuccessful) return@await null
            val source = response.body.source()
            source.request(MAX_HEAD_BYTES)
            source.buffer.readUtf8(minOf(source.buffer.size, MAX_HEAD_BYTES))
        } ?: return null
        return parsing { tenorGifFromHtml(head) }
    }

    /** The GIF URL in a Tenor page's HTML (see [tenorGif]), or null. Pure, for tests. */
    fun tenorGifFromHtml(html: String): String? {
        val head = html.substringBefore("</head>")
        val metas = META.findAll(head).mapNotNull { m ->
            val key = ATTR_KEY.find(m.value)?.groupValues?.get(2)?.lowercase() ?: return@mapNotNull null
            val content = ATTR_CONTENT.find(m.value)?.groupValues?.get(1)?.replace("&amp;", "&") ?: return@mapNotNull null
            key to content
        }.toList()
        return listOf("og:image", "twitter:image", "og:url")
            .flatMap { k -> metas.filter { it.first == k }.map { it.second } }
            .firstOrNull(::isTenorGif)
    }

    private fun isTenorGif(link: String): Boolean {
        val url = link.toHttpUrlOrNull() ?: return false
        val host = url.host.lowercase()
        return url.scheme == "https" && (host == "tenor.com" || host.endsWith(".tenor.com")) && url.encodedPath.lowercase().endsWith(".gif")
    }

    /** Tenor's head (with the meta tags) ended after about 21 KB; 64 KB leaves room without reading the whole page. */
    private const val MAX_HEAD_BYTES = 64L * 1024
    private val META = Regex("""<meta\b[^>]*>""", RegexOption.IGNORE_CASE)
    private val ATTR_KEY = Regex("""\b(property|name)\s*=\s*"([^"]*)"""", RegexOption.IGNORE_CASE)
    private val ATTR_CONTENT = Regex("""\bcontent\s*=\s*"([^"]*)"""", RegexOption.IGNORE_CASE)

    @Serializable
    private data class OEmbed(@SerialName("thumbnail_url") val thumbnailUrl: String? = null)

    private val GIPHY_ID = Regex("[A-Za-z0-9]{5,40}")
}
