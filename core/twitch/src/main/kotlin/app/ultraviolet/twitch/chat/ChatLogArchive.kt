package app.ultraviolet.twitch.chat

import app.ultraviolet.twitch.MAX_TEXT_BYTES
import app.ultraviolet.twitch.TwitchJson
import app.ultraviolet.twitch.await
import app.ultraviolet.twitch.getText
import app.ultraviolet.twitch.int
import app.ultraviolet.twitch.objects
import app.ultraviolet.twitch.parsing
import kotlinx.serialization.json.JsonObject
import okhttp3.ConnectionSpec
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okio.BufferedSource
import java.io.IOException
import java.time.LocalDate

/**
 * Older chat of a channel from a public chat log service with the justlog / rustlog API (logs.ivr.fi and other
 * instances). Each logs its own list of channels, for as long as it keeps them (months, often years); a channel it
 * doesn't log has no dates to offer. Unlike recent-messages (the last 800 lines of the last 24 hours) this reaches
 * back day by day, for "Load earlier messages".
 *
 * The service learns which channel is looked at (and the phone's IP address), never the login.
 */
class ChatLogArchive(private val http: OkHttpClient) {
    /** For a service the user entered with http:// (one on the home network, say); [http] itself may be TLS only. */
    private val plainHttp by lazy {
        http.newBuilder().connectionSpecs(listOf(ConnectionSpec.MODERN_TLS, ConnectionSpec.CLEARTEXT)).build()
    }

    private fun client(url: HttpUrl): OkHttpClient = if (url.isHttps) http else plainHttp

    /**
     * The UTC days [login] has logs for at [baseUrl], newest first. Empty when the service doesn't log the channel
     * (it answers 404 then); throws on network errors.
     */
    suspend fun days(baseUrl: String, login: String): List<LocalDate> {
        val url = base(baseUrl).newBuilder().addPathSegment("list").addQueryParameter("channel", login.lowercase()).build()
        val text = client(url).getText(url, "Chat logs") ?: return emptyList()
        return parsing { parseDays(text) }
    }

    /**
     * One page of [login]'s chat on [day] (UTC), newest first as the service sends it: [limit] lines after skipping
     * the newest [offset]. Read up to [READ_CAP] lines, in case the service ignores the limit. Throws on network
     * errors; a day without logs is empty.
     */
    suspend fun page(baseUrl: String, login: String, day: LocalDate, limit: Int, offset: Int): Page {
        val lines = rawLines(baseUrl, login, day, limit, offset)
        return Page(parsing { RecentMessages.parse(lines) }, lines.size)
    }

    /**
     * When the line [offset] lines back from the end of [day] was sent (epoch millis): null when the day has fewer
     * lines, 0 for a line without a time. For finding where older chat starts on a busy day without reading it all.
     */
    suspend fun sentAt(baseUrl: String, login: String, day: LocalDate, offset: Int): Long? {
        val line = rawLines(baseUrl, login, day, 1, offset).firstOrNull() ?: return null
        return IrcMessage.parse(line)?.tags?.get("tmi-sent-ts")?.toLongOrNull() ?: 0L
    }

    /**
     * The first offset (lines back from the end of [day]) whose line is older than [before], by doubling then
     * halving: about two dozen one-line requests for a day of 100,000 lines. The day's line count when none is.
     * With [tolerance] above 1 the search stops once the answer is known to within that many lines and gives the
     * earliest offset it could be (a page of at least [tolerance] lines from there reaches the older chat).
     *
     * [seek] keeps what was learned: a search cut short (a slow service, a timeout) goes on from there when called
     * again with the same one.
     */
    suspend fun seekBefore(
        baseUrl: String,
        login: String,
        day: LocalDate,
        before: Long,
        step: Int,
        tolerance: Int = 1,
        seek: Seek = Seek(),
    ): Int {
        seek.result?.let { return it }
        fun older(t: Long?) = t == null || t < before
        if (seek.probe == 0) {
            if (older(sentAt(baseUrl, login, day, 0))) return 0.also { seek.result = it }
            seek.probe = step
        }
        if (seek.olderAt < 0) {
            while (!older(sentAt(baseUrl, login, day, seek.probe))) {
                seek.newer = seek.probe
                if (seek.probe >= MAX_SEEK) return seek.probe.also { seek.result = it }
                seek.probe *= 2
            }
            seek.olderAt = seek.probe
        }
        while (seek.olderAt - seek.newer > tolerance.coerceAtLeast(1)) {
            val mid = (seek.newer + seek.olderAt) ushr 1
            if (older(sentAt(baseUrl, login, day, mid))) seek.olderAt = mid else seek.newer = mid
        }
        return (seek.newer + 1).also { seek.result = it }
    }

    /** Progress of a [seekBefore]: [newer] is known to be newer than the time, [olderAt] (once found) older. */
    class Seek {
        internal var probe = 0
        internal var newer = 0
        internal var olderAt = -1
        internal var result: Int? = null
    }

    private suspend fun rawLines(baseUrl: String, login: String, day: LocalDate, limit: Int, offset: Int): List<String> {
        val url = base(baseUrl).newBuilder()
            .addPathSegment("channel")
            .addPathSegment(login.lowercase())
            .addPathSegment(day.year.toString())
            .addPathSegment(day.monthValue.toString())
            .addPathSegment(day.dayOfMonth.toString())
            .addQueryParameter("raw", null)
            .addQueryParameter("reverse", null)
            .addQueryParameter("limit", limit.toString())
            .apply { if (offset > 0) addQueryParameter("offset", offset.toString()) }
            .build()
        return client(url).newCall(Request.Builder().url(url).build()).await {
            if (it.code == 404) return@await emptyList()
            if (!it.isSuccessful) throw IOException("Chat logs: HTTP ${it.code}")
            val lines = ArrayList<String>()
            val source = it.body.source()
            var left = MAX_TEXT_BYTES
            while (lines.size < READ_CAP && left > 0) {
                val line = source.line() ?: break
                left -= line.length
                if (line.isNotBlank()) lines += line
            }
            lines
        }
    }

    /** The next line, null at the end. The service is anyone's (the user picks it): a line without an end isn't read. */
    private fun BufferedSource.line(): String? {
        if (exhausted()) return null
        if (indexOf('\n'.code.toByte(), 0, MAX_LINE_BYTES) < 0 && request(MAX_LINE_BYTES)) throw IOException("Chat logs: line too long")
        return readUtf8Line()
    }

    /** [events] as parsed from [lineCount] lines the service sent (so the caller can tell a full page). */
    class Page(val events: List<ChatEvent>, val lineCount: Int)

    companion object {
        const val DEFAULT_URL = "https://logs.ivr.fi"
        /** At most this many lines are read from one answer. */
        const val READ_CAP = 5_000
        /** Twitch's own lines end at 8 KB of tags and half a KB of text. */
        private const val MAX_LINE_BYTES = 64L * 1024
        /** [seekBefore] gives up past this many lines (then reads on from there). */
        private const val MAX_SEEK = 1 shl 20

        private fun base(baseUrl: String): HttpUrl = baseUrl.trim().trimEnd('/').toHttpUrl()

        /** Whether [url] can be used as a service address (http or https, with a host). */
        fun isValidUrl(url: String): Boolean = runCatching { base(url).host.isNotEmpty() }.getOrDefault(false)

        /**
         * The service's list of log dates, newest first: `{"availableLogs":[{"year":"2025","month":"6","day":"3"}]}`
         * (numbers may come as strings or numbers). Entries without a day (monthly user logs) are skipped.
         */
        fun parseDays(body: String): List<LocalDate> {
            val root = runCatching { TwitchJson.parseToJsonElement(body) }.getOrNull() as? JsonObject ?: return emptyList()
            return root.objects("availableLogs").mapNotNull { o ->
                val y = o.int("year") ?: return@mapNotNull null
                val m = o.int("month") ?: return@mapNotNull null
                val d = o.int("day") ?: return@mapNotNull null
                runCatching { LocalDate.of(y, m, d) }.getOrNull()
            }.distinct().sortedDescending()
        }
    }
}
