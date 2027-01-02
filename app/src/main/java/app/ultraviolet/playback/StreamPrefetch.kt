package app.ultraviolet.playback

import android.os.SystemClock
import app.ultraviolet.debug.DebugLog
import app.ultraviolet.di.AppScope
import app.ultraviolet.session.WebLoginStore
import app.ultraviolet.settings.SettingsStore
import app.ultraviolet.twitch.await
import app.ultraviolet.twitch.playback.PlaybackException
import app.ultraviolet.twitch.playback.PlaybackResolver
import app.ultraviolet.twitch.text
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Gets a channel's stream ready before its screen asks for it, so a tap on a stream starts playing as soon as
 * possible:
 *
 * - [warm] starts finding the stream (StreamSource: access token, master playlist) the moment a stream card is
 *   pressed, before the tap is even complete, and every channel opening goes through it too; [resolve] (the channel
 *   screen) takes that answer instead of asking Twitch again. An answer is used once and only while fresh
 *   ([FRESH_MS]); a retry or a later visit asks Twitch anew.
 * - The master playlist just downloaded is handed to the player ([PrimedPlaylists]), so it isn't downloaded a
 *   second time.
 * - The connections the player needs next are opened meanwhile: the playlist server (one small media playlist) and
 *   the segment server (a HEAD request for a segment), through the app's HTTP client whose connection pool the
 *   player shares, so its first playlist and first segment don't wait for DNS, TCP and TLS.
 *
 * Every step fails softly: whatever goes wrong here, the channel screen resolves the stream itself as before.
 */
@Singleton
class StreamPrefetch @Inject constructor(
    private val resolver: PlaybackResolver,
    private val settings: SettingsStore,
    private val webLogin: WebLoginStore,
    private val http: OkHttpClient,
    @AppScope private val scope: CoroutineScope,
) {
    private class Entry(val key: String, val at: Long, val job: Deferred<ResolvedStream>)

    private val entries = ConcurrentHashMap<String, Entry>()
    /** Hosts whose connection was opened recently (no second warm-up for them meanwhile). */
    private val warmedHosts = ConcurrentHashMap<String, Long>()

    /** Starts finding [login]'s stream now (a press on its card, or the channel being opened). Cheap to repeat. */
    fun warm(login: String) {
        if (login.isBlank()) return
        scope.launch { runCatching { entry(login.lowercase()) } }
    }

    /** [login]'s stream: the answer [warm] started if it is fresh, otherwise found now. */
    suspend fun resolve(login: String): ResolvedStream {
        val name = login.lowercase()
        val e = entry(name)
        entries.remove(name, e) // used once: a retry or a later visit asks Twitch again
        return try {
            e.job.await()
        } catch (c: CancellationException) {
            throw c
        } catch (ex: PlaybackException.Offline) {
            throw ex
        } catch (ex: PlaybackException.IntegrityRequired) {
            throw ex // Twitch's refusal, not a blip: asking again at once gets the same answer
        } catch (ex: Exception) {
            // The early attempt failed (a network blip while pressing): one attempt now, as before.
            DebugLog.warn(TAG, "Early stream lookup failed (${ex.javaClass.simpleName}); asking again")
            find(name, prefetched = false)
        }
    }

    private suspend fun entry(name: String): Entry {
        webLogin.awaitLoaded()
        val proxy = settings.proxy.first()
        // Logging in or out, or changing the proxy, makes an earlier answer the wrong one.
        val key = "${webLogin.login.value}|${proxy.usable}|${proxy.template}"
        val now = SystemClock.elapsedRealtime()
        entries.values.removeAll { now - it.at > FRESH_MS } // bounded: only what was pressed in the last moments
        val e = entries.compute(name) { _, old ->
            if (old != null && old.key == key && now - old.at <= FRESH_MS && !old.job.isFailed()) {
                old
            } else {
                Entry(key, now, scope.async(start = CoroutineStart.LAZY) { find(name, prefetched = true) })
            }
        }!!
        e.job.start() // outside the map's lock; nothing happens when it runs already
        return e
    }

    @OptIn(ExperimentalCoroutinesApi::class) // getCompletionExceptionOrNull
    private fun Deferred<*>.isFailed(): Boolean = isCompleted && getCompletionExceptionOrNull() != null

    private suspend fun find(name: String, prefetched: Boolean): ResolvedStream {
        val started = SystemClock.elapsedRealtime()
        val resolved = StreamSource.resolve(name, resolver, settings.proxy.first(), webLogin.login.value, webLogin.benefits)
        val playback = resolved.playback
        if (playback.masterPlaylist.isNotEmpty()) PrimedPlaylists.put(playback.masterPlaylistUrl, playback.masterPlaylist)
        DebugLog.log(TAG, "Stream found in ${SystemClock.elapsedRealtime() - started} ms" + if (prefetched) " (started early)" else "")
        scope.launch { openConnections(playback.variants.minByOrNull { it.bandwidth }?.uri) }
        return resolved
    }

    /**
     * Opens the connections to the playlist server and the segment server: one media playlist (the smallest, they
     * all live on the same server) and a HEAD request for its newest segment. Nothing of it is kept.
     */
    private suspend fun openConnections(playlistUrl: String?) {
        if (playlistUrl == null) return
        withTimeoutOrNull(WARM_TIMEOUT_MS) {
            runCatching {
                val base = playlistUrl.toHttpUrlOrNull() ?: return@runCatching
                if (!claimHost(base.host)) return@runCatching
                val text = http.newCall(Request.Builder().url(base).build()).await().use { if (it.isSuccessful) it.body.text() else null }
                    ?: return@runCatching
                val segment = newestSegment(text)?.let { base.resolve(it) } ?: return@runCatching
                if (!claimHost(segment.host)) return@runCatching
                http.newCall(Request.Builder().url(segment).head().build()).await().close()
            }
        }
    }

    private fun claimHost(host: String): Boolean {
        val now = SystemClock.elapsedRealtime()
        val last = warmedHosts.put(host, now)
        if (warmedHosts.size > 32) warmedHosts.entries.removeAll { now - it.value > HOST_WARM_MS }
        return last == null || now - last > HOST_WARM_MS
    }

    companion object {
        private const val TAG = "playback"
        /** How long an answer found early is used: tokens last far longer, this only bounds staleness. */
        const val FRESH_MS = 30_000L
        private const val WARM_TIMEOUT_MS = 5_000L
        /** A connection opened this recently is very likely still in the pool (OkHttp keeps idle ones 5 minutes). */
        private const val HOST_WARM_MS = 60_000L

        /** The newest segment of a media playlist (its last URI line, or Twitch's prefetch segment). */
        fun newestSegment(playlist: String): String? = playlist.lineSequence()
            .map { it.trim() }
            .mapNotNull { line ->
                when {
                    line.startsWith("#EXT-X-TWITCH-PREFETCH:") -> line.substringAfter(':')
                    line.isEmpty() || line.startsWith("#") -> null
                    else -> line
                }
            }
            .lastOrNull()
    }
}

/**
 * Playlists already downloaded, for the player's first request of exactly that URL (PlaylistFilteringDataSource):
 * the master playlist found when the stream was resolved. Each is handed out once and only within [TTL_MS];
 * everything else (reloads, media playlists) is downloaded as usual.
 */
object PrimedPlaylists {
    private const val TTL_MS = 60_000L
    private const val MAX = 8
    private class Primed(val text: String, val at: Long)

    private val primed = ConcurrentHashMap<String, Primed>()

    fun put(url: String, text: String, now: Long = SystemClock.elapsedRealtime()) {
        if (primed.size >= MAX) primed.entries.removeAll { now - it.value.at > TTL_MS }
        if (primed.size >= MAX) primed.clear()
        primed[url] = Primed(text, now)
    }

    /** The primed copy of [url] if fresh, taken out (null otherwise). */
    fun take(url: String, now: Long = SystemClock.elapsedRealtime()): String? =
        primed.remove(url)?.takeIf { now - it.at <= TTL_MS }?.text
}
