package app.ultraviolet.events

import android.content.Context
import app.ultraviolet.debug.DebugLog
import app.ultraviolet.di.AppScope
import app.ultraviolet.twitch.await
import app.ultraviolet.twitch.catching
import app.ultraviolet.twitch.events.EventBook
import app.ultraviolet.twitch.orElse
import app.ultraviolet.twitch.text
import app.ultraviolet.update.AppUpdates
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The event book the app goes by ([EventBook]): `events/events.json` of the repository's default branch, so names, looks and
 * whole new bars arrive without an app update. Until GitHub answers it is the one fetched last, or the copy in the app. Fetched
 * only while a channel is open and at most every [RECHECK_MS]; nothing about the viewer or the channel goes along.
 */
@Singleton
class EventBooks internal constructor(
    private val http: OkHttpClient,
    private val scope: CoroutineScope,
    private val url: String,
    private val file: File,
    private val packaged: () -> String,
    private val clock: () -> Long,
) {
    @Inject constructor(@ApplicationContext context: Context, http: OkHttpClient, @AppScope scope: CoroutineScope) : this(
        http, scope,
        url = URL,
        file = File(context.cacheDir, "event_book"),
        packaged = { context.assets.open(ASSET).use { it.readBytes().decodeToString() } },
        clock = System::currentTimeMillis,
    )

    private val _book = MutableStateFlow(EventBook())
    val book: StateFlow<EventBook> = _book.asStateFlow()

    private val lock = Mutex()
    private var loaded = false
    /** GitHub's mark for the book in use. */
    private var etag: String? = null
    private var askedAt = 0L

    /** A channel opens (or is still open): reads the book, and looks for a newer one when the last look is old enough. */
    fun refresh() {
        if (loaded && clock() - askedAt < RECHECK_MS) return
        scope.launch { withContext(Dispatchers.IO) { update() } }
    }

    internal suspend fun update() {
        if (!lock.tryLock()) return // under way
        try {
            if (!loaded) load()
            if (clock() - askedAt < RECHECK_MS) return
            askedAt = clock()
            catching { fetch() }.orElse { e ->
                // Offline, most likely: again in a few minutes.
                askedAt = clock() - RECHECK_MS + RETRY_MS
                DebugLog.warn(TAG, "Event list not fetched: ${e.message?.take(80) ?: e.javaClass.simpleName}")
            }
        } finally {
            lock.unlock()
        }
    }

    /** What was fetched last (its first line is GitHub's mark), else the app's own copy. */
    private fun load() {
        val kept = runCatching { file.takeIf { it.length() in 1..EventBook.MAX_BYTES + 1_000 }?.readText() }.getOrNull()
        val book = kept?.let { t -> runCatching { EventBook.parse(t.substringAfter('\n')) }.getOrNull() }
        if (book != null) etag = kept.substringBefore('\n').ifBlank { null }
        _book.value = book ?: runCatching { EventBook.parse(packaged()) }.getOrDefault(EventBook())
        loaded = true
    }

    private suspend fun fetch() {
        val request = Request.Builder().url(url).apply { etag?.let { header("If-None-Match", it) } }.build()
        val (text, mark) = http.newCall(request).await { r ->
            if (r.code == 304) return@await null to null
            if (!r.isSuccessful) throw IOException("HTTP ${r.code}")
            r.body.text(EventBook.MAX_BYTES) to r.header("ETag")
        }
        if (text == null) return
        val book = EventBook.parse(text)
        _book.value = book
        etag = mark
        DebugLog.log(TAG, "Event list fetched: ${book.giftEvents.size} looks, ${book.bars.size} bars, ${book.off.size} switched off")
        runCatching {
            // Whole or not at all: a half-written one would be read next time.
            val new = File(file.path + ".new")
            new.writeText(mark.orEmpty().replace("\n", "") + "\n" + text)
            if (!new.renameTo(file)) new.delete()
        }
    }

    companion object {
        /** Its name in the repository's `events` folder and in the app (`packageEvents` in app/build.gradle.kts). */
        const val ASSET = "events.json"
        const val URL = "https://raw.githubusercontent.com/${AppUpdates.REPO}/main/events/$ASSET"
        internal const val RECHECK_MS = 30 * 60_000L
        internal const val RETRY_MS = 5 * 60_000L
        private const val TAG = "events"
    }
}
