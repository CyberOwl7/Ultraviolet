package app.ultraviolet.emotes

import android.content.Context
import android.content.res.Configuration
import android.graphics.Bitmap
import android.net.ConnectivityManager
import androidx.core.graphics.createBitmap
import app.ultraviolet.di.AppScope
import app.ultraviolet.twitch.chat.Fragment
import app.ultraviolet.twitch.emotes.Emote
import app.ultraviolet.twitch.emotes.EmoteProvider
import app.ultraviolet.twitch.emotes.twitchEmoteUrl
import coil3.SingletonImageLoader
import coil3.asImage
import coil3.decode.DecodeResult
import coil3.decode.Decoder
import coil3.request.CachePolicy
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Downloads emote images (Twitch's, 7TV, BTTV and FFZ) and chat badges into the image disk cache before chat needs
 * them, in the size chat will ask for, so they appear at once instead of popping in one by one.
 *
 * One queue with three priorities, worked by [CONCURRENT] downloads at a time: [Priority.Now] (the emotes a
 * channel's chat uses most, the moment it opens), [Priority.Soon] (the channel's own emotes and badges), [Priority.Later]
 * (global emotes). Whatever a newly opened channel needs goes ahead of what is still queued. Items marked `decode`
 * are also decoded into the memory cache (static images only; Coil doesn't keep animations there). On a metered
 * connection each batch of Soon/Later items stops after [METERED_LIMIT] images.
 *
 * Background pre-caching ([EmoteCacheWorker]) uses [downloadMissing] instead: two at a time, skipping images that
 * are on disk already, and stopping as soon as the app is used.
 */
@Singleton
class EmotePrefetcher @Inject constructor(
    @ApplicationContext private val context: Context,
    @AppScope private val scope: CoroutineScope,
) {
    enum class Priority { Now, Soon, Later }

    private class Item(val url: String, val decode: Boolean)

    /** URLs already fetched (or queued) in this run of the app. */
    private val fetched: MutableSet<String> = ConcurrentHashMap.newKeySet()
    private val queues = Array(Priority.entries.size) { ArrayDeque<Item>() }
    private val signal = Channel<Unit>(Channel.UNLIMITED)

    init {
        repeat(CONCURRENT) {
            scope.launch(Dispatchers.IO) {
                for (s in signal) {
                    val item = next() ?: continue
                    download(item.url, item.decode)
                }
            }
        }
    }

    /** Queues [urls] at [priority]; [decode] also decodes them into the memory cache. */
    fun enqueue(urls: Collection<String>, priority: Priority, decode: Boolean = false) {
        val limit = if (priority != Priority.Now && metered()) METERED_LIMIT else Int.MAX_VALUE
        // A download and a decode of the same image are separate jobs: a decode may follow an earlier download.
        val fresh = urls.asSequence().distinct().filter { fetched.add(fetchKey(it, decode)) }.take(limit).toList()
        if (fresh.isEmpty()) return
        synchronized(queues) {
            val queue = queues[priority.ordinal]
            // Newest first within a priority: what was asked for last (the channel just opened) is what's on screen.
            fresh.asReversed().forEach { queue.addFirst(Item(it, decode)) }
        }
        repeat(fresh.size) { signal.trySend(Unit) }
    }

    /** Third-party emotes of [channelEmotes] and Twitch emotes in [twitch] and [badgeUrls] soon; [globalEmotes] later. */
    fun prefetch(
        channelEmotes: List<Emote>,
        globalEmotes: List<Emote> = emptyList(),
        twitch: List<Emote> = emptyList(),
        badgeUrls: Collection<String> = emptyList(),
        dark: Boolean = true,
    ) {
        val scale = chatScale()
        enqueue(badgeUrls + channelEmotes.map { chatUrl(it, scale, dark) } + twitch.map { chatUrl(it, scale, dark) }, Priority.Soon)
        enqueue(globalEmotes.map { chatUrl(it, scale, dark) }, Priority.Later)
    }

    private fun next(): Item? = synchronized(queues) { queues.firstNotNullOfOrNull { it.removeFirstOrNull() } }

    private suspend fun download(url: String, decode: Boolean) {
        val loader = SingletonImageLoader.get(context)
        val request = ImageRequest.Builder(context)
            .data(url)
            .diskCachePolicy(CachePolicy.ENABLED)
            .apply {
                if (!decode) {
                    memoryCachePolicy(CachePolicy.DISABLED)
                    // The network fetcher has already written the file to the disk cache when a decoder runs: skip it.
                    decoderFactory { _, _, _ -> Decoder { DecodeResult(placeholder.asImage(), isSampled = false) } }
                }
            }
            .build()
        val ok = runCatching { loader.execute(request) is SuccessResult }.getOrDefault(false)
        if (!ok) fetched.remove(fetchKey(url, decode))
    }

    private fun fetchKey(url: String, decode: Boolean) = if (decode) "decode:$url" else url

    /** Whether [url] is in the image disk cache already. */
    fun isCached(url: String): Boolean {
        val cache = SingletonImageLoader.get(context).diskCache ?: return false
        return runCatching { cache.openSnapshot(url)?.use { true } ?: false }.getOrDefault(false)
    }

    /**
     * For background work: downloads those of [urls] that aren't on disk yet, [concurrency] at a time, until
     * [stop] says so. Returns how many it downloaded.
     */
    suspend fun downloadMissing(urls: List<String>, concurrency: Int = 2, stop: () -> Boolean): Int {
        val done = AtomicInteger()
        val permits = Semaphore(concurrency)
        coroutineScope {
            for (url in urls.distinct()) {
                if (stop()) break
                if (isCached(url)) continue
                permits.acquire()
                launch(Dispatchers.IO) {
                    try {
                        if (!stop()) {
                            download(url, decode = false)
                            done.incrementAndGet()
                        }
                    } finally {
                        permits.release()
                    }
                }
            }
        }
        return done.get()
    }

    /** The image scale (1-3) chat uses for an emote two lines of 14 sp text high, on this screen. */
    fun chatScale(): Int {
        val metrics = context.resources.displayMetrics
        val px = CHAT_EMOTE_SP * metrics.density * context.resources.configuration.fontScale
        return emoteScale(px)
    }

    /** Whether the phone is in dark mode, which chat's Twitch emotes come in a version for. */
    fun dark(): Boolean =
        (context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES

    private fun metered(): Boolean =
        context.getSystemService(ConnectivityManager::class.java)?.isActiveNetworkMetered ?: true

    companion object {
        private const val CONCURRENT = 4
        const val METERED_LIMIT = 250
        /** Chat's emote height: twice the 14 sp font (see ChatText). */
        private const val CHAT_EMOTE_SP = 28f
        private val placeholder: Bitmap by lazy { createBitmap(1, 1, Bitmap.Config.ALPHA_8) }

        /**
         * The URL chat loads for [emote] at [scale]: for Twitch emotes the one their chat fragment gives ("default",
         * i.e. the animated GIF, for animated ones, else "static").
         */
        fun chatUrl(emote: Emote, scale: Int, dark: Boolean): String =
            if (emote.provider == EmoteProvider.Twitch) twitchEmoteUrl(emote.id, emote.animated, scale, dark)
            else emote.url(scale, gif = !animatesWebp)

        /** The URL chat loads for an emote fragment of a message, as [chatUrl]. */
        fun chatUrl(fragment: Fragment, scale: Int, dark: Boolean): String? = when (fragment) {
            is Fragment.Emote -> twitchEmoteUrl(fragment.id, fragment.animated, scale, dark)
            is Fragment.ThirdPartyEmote -> chatUrl(fragment.emote, scale, dark)
            else -> null
        }
    }
}
