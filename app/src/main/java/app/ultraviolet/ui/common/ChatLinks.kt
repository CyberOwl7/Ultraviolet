package app.ultraviolet.ui.common

import android.content.Context
import android.content.Intent
import androidx.compose.ui.platform.UriHandler
import androidx.core.net.toUri
import app.ultraviolet.channels.twitchChannelUrl
import app.ultraviolet.ui.video.VideoRoute
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** Links in chat messages: where they are in the text, and where tapping one goes. */
object ChatLinks {
    /** A link found in text: [start] until [end], opened as [url] (https:// added to a bare address). */
    data class Found(val start: Int, val end: Int, val url: String)

    /**
     * Addresses with a scheme (http/https), starting with "www.", or bare with a common top-level domain
     * (twitch.tv/x, youtu.be/x, example.com): a bare "word.word" like "e.g" or "file.txt" isn't one, nor the domain
     * of an e-mail address.
     */
    private val LINK = Regex(
        """(?i)(?<![@/\w.-])(?:https?://[^\s<>"]+|www\.[^\s<>"]+|(?:[a-z0-9-]+\.)+(?:$TLDS)(?:[/?#][^\s<>"]*)?(?![\w.-]*[a-z0-9]))""",
    )
    /** Few, so chat words like "Mr.Me" or "go.to" don't become links; any address with https:// or www. still does. */
    private const val TLDS = "com|net|org|tv|gg|io|ly|be|app|dev|gl|info|xyz|live|link|uk|au|ca|de|eu|fm"
    /** Punctuation that ends a sentence rather than the link ("see twitch.tv/x." or "(example.com)"). */
    private const val TRAILING = ".,!?:;'\")]}>"

    fun find(text: String): List<Found> {
        // Every link kept below contains a dot, so text without one has none.
        if ('.' !in text) return emptyList()
        return LINK.findAll(text).mapNotNull { m ->
            var end = m.range.last + 1
            while (end > m.range.first && text[end - 1] in TRAILING) {
                // Keep a closing bracket that has its opening one inside the link (wikipedia.org/wiki/X_(y)).
                val c = text[end - 1]
                if (c == ')' && text.substring(m.range.first, end - 1).count { it == '(' } > text.substring(m.range.first, end - 1).count { it == ')' }) break
                end--
            }
            val raw = text.substring(m.range.first, end)
            if (raw.isEmpty() || '.' !in raw) return@mapNotNull null
            // Only a link that starts with its scheme has one: "://" further in (web.archive.org/web/2020/https://…)
            // is part of a bare address, which still needs https:// in front.
            val hasScheme = raw.startsWith("http://", ignoreCase = true) || raw.startsWith("https://", ignoreCase = true)
            Found(m.range.first, end, if (hasScheme) raw else "https://$raw")
        }.toList()
    }

    private val CHANNEL = Regex("^[a-zA-Z0-9_]{2,25}$")

    /** The channel a link shows, when it's a twitch.tv/<channel> page the app opens itself; else null. */
    fun channelLogin(url: String): String? {
        // (Not java.net.URI: it refuses a whole link for a character browsers let pass, such as a | after the ?.)
        val link = url.toHttpUrlOrNull() ?: return null
        if (link.host !in TwitchLinks.HOSTS) return null
        val name = link.pathSegments.filter { it.isNotEmpty() }.singleOrNull() ?: return null
        if (!CHANNEL.matches(name)) return null
        if (TwitchLinks.isWebOnly("https", "twitch.tv", "/$name")) return null
        return name.lowercase()
    }

    private val SLUG = Regex("^[A-Za-z0-9_-]{4,100}$")
    private val NOT_CLIPS = setOf("embed", "create", "api", "login", "logout")
    private val TIME = Regex("^(?:(\\d+)h)?(?:(\\d+)m)?(?:(\\d+)s?)?$")

    /**
     * The clip or video a link shows, for the app's player: `clips.twitch.tv/<slug>` (or `/embed?clip=<slug>`),
     * `twitch.tv/<channel>/clip/<slug>`, or `twitch.tv/videos/<id>` with its `?t=1h2m3s` start; else null.
     * Only what the link says: the player looks up the title and channel.
     */
    fun videoRoute(url: String): VideoRoute? {
        val uri = runCatching { java.net.URI(url) }.getOrNull() ?: return null
        if (uri.scheme?.lowercase() !in setOf("http", "https")) return null
        val host = uri.host?.lowercase() ?: return null
        val parts = uri.path.orEmpty().split('/').filter { it.isNotEmpty() }
        fun clip(slug: String?, login: String = "") =
            slug?.takeIf { SLUG.matches(it) && it.lowercase() !in NOT_CLIPS }
                ?.let { VideoRoute(VideoRoute.KIND_CLIP, it, login = login, channelName = "", title = "") }
        return when {
            host == "clips.twitch.tv" -> clip(if (parts.firstOrNull() == "embed") param(uri, "clip") else parts.singleOrNull())
            host !in TwitchLinks.HOSTS -> null
            parts.size == 3 && parts[1].lowercase() == "clip" && CHANNEL.matches(parts[0]) -> clip(parts[2], parts[0].lowercase())
            // Twitch's mobile site shares clips as m.twitch.tv/clip/<slug>.
            parts.size == 2 && parts[0].lowercase() == "clip" -> clip(parts[1])
            parts.size == 2 && parts[0].lowercase() == "videos" && parts[1].isNotEmpty() && parts[1].all { it.isDigit() } ->
                VideoRoute(
                    VideoRoute.KIND_VIDEO, parts[1], login = "", channelName = "", title = "",
                    startSeconds = param(uri, "t")?.let { seconds(it) } ?: 0,
                )
            else -> null
        }
    }

    /** A link's start time, "1h2m3s", "90s" or "90", in seconds; null when it isn't one. */
    fun seconds(t: String): Int? {
        if (t.isEmpty()) return null
        val m = TIME.matchEntire(t) ?: return null
        val (h, min, sec) = m.destructured
        // In Long, digits capped so nothing overflows; a time past Int range isn't a start time (null).
        if (h.length > 12 || min.length > 12 || sec.length > 12) return null
        fun part(s: String): Long = s.toLongOrNull() ?: 0L
        val total = part(h) * 3600 + part(min) * 60 + part(sec)
        return total.takeIf { it <= Int.MAX_VALUE }?.toInt()
    }

    private fun param(uri: java.net.URI, key: String): String? =
        uri.rawQuery?.split('&')?.firstNotNullOfOrNull { p -> p.split('=', limit = 2).takeIf { it.size == 2 && it[0] == key }?.get(1) }

    /** Whether [url] is on Twitch (any page). */
    fun isTwitch(url: String): Boolean = TwitchLinks.isTwitchHost(runCatching { java.net.URI(url).host }.getOrNull())

    /** Whether [url] is a web page: nothing else that Android could open (another app's own scheme, a file). */
    fun isWeb(url: String): Boolean = url.startsWith("https://", ignoreCase = true) || url.startsWith("http://", ignoreCase = true)

    /**
     * Opens a chat link: a Twitch channel in the app ([onChannel] when given, else the stream screen), and a clip
     * or video in its player when [openVideo] is given;
     * another twitch.tv page (clips, videos, settings, ...) in the
     * browser, not Twitch's own app (it claims every twitch.tv link); anything else wherever Android sends it (the
     * browser, or an app that handles it, like YouTube), the browser if nothing does. Only web links: what the text
     * of a chat message or a profile says goes no further than that.
     */
    fun open(
        context: Context,
        url: String,
        openVideo: ((VideoRoute) -> Unit)? = null,
        onChannel: ((login: String) -> Unit)? = null,
    ) {
        if (!isWeb(url)) return
        if (openVideo != null) videoRoute(url)?.let { route ->
            openVideo(route)
            return
        }
        channelLogin(url)?.let { login ->
            if (onChannel != null) {
                onChannel(login)
                return
            }
            if (openChannel(context, login)) return
        }
        if (isTwitch(url)) {
            Browser.open(context, url)
            return
        }
        val intent = Intent(Intent.ACTION_VIEW, url.toUri()).addCategory(Intent.CATEGORY_BROWSABLE)
        if (runCatching { context.startActivity(intent) }.isFailure) Browser.open(context, url)
    }

    /** Opens [login]'s channel in the app (a twitch.tv link the app handles itself); whether that worked. */
    fun openChannel(context: Context, login: String): Boolean {
        val intent = Intent(Intent.ACTION_VIEW, twitchChannelUrl(login).toUri()).setPackage(context.packageName)
        return runCatching { context.startActivity(intent) }.isSuccess
    }

    /** What links in Compose text (LinkAnnotation.Url) open with: see [open]. */
    class Handler(
        private val context: Context,
        private val openVideo: ((VideoRoute) -> Unit)? = null,
        private val openChannel: ((login: String) -> Unit)? = null,
    ) : UriHandler {
        override fun openUri(uri: String) = open(context, uri, openVideo, openChannel)
    }
}
