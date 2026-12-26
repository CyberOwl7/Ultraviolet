package app.ultraviolet.twitch.spade

import app.ultraviolet.twitch.await
import app.ultraviolet.twitch.text
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.util.Base64

/**
 * Twitch's web player's "minute-watched" report: about once a minute while a stream plays, it tells spade (Twitch's
 * analytics endpoint) which account watches which broadcast. As far as is known, watch time, channel points and
 * watch streaks are credited from these reports, not from GQL, so no integrity token is involved. Channel-points
 * farmers have sent them this way for years; Twitch can change or check the format at any time.
 *
 * NOT an official API. The spade address isn't fixed: it is read from the settings script that twitch.tv's channel
 * page loads (or from the page itself), once per run, and looked up again after a failure.
 */
class MinuteWatched(
    private val http: OkHttpClient,
    private val siteUrl: String = "https://www.twitch.tv",
    private val userAgent: String = DESKTOP_USER_AGENT,
    /** Called once when reports switch to DNS over HTTPS, with why the phone's DNS didn't do (for the debug log). */
    private val onHttpsDns: (reason: String) -> Unit = {},
) {
    /** What one report says. */
    data class Watch(
        /** The twitch.tv account that watches (the web login's user ID). */
        val userId: String,
        val channelId: String,
        val channelLogin: String,
        /** The stream's ID (Helix `streams.id`). */
        val broadcastId: String,
        val gameId: String? = null,
        val gameName: String? = null,
    )

    /**
     * A past broadcast or clip that plays ([sessionId]: one for each time it is opened), for [Moment]s of it. In the
     * form the web player was seen sending in 2026 (from other open-source Twitch clients).
     */
    data class Replay(
        val userId: String,
        val channelId: String,
        val channelLogin: String,
        /** The video's ID, or the clip's number (not its slug). */
        val videoId: String,
        /** Null for a past broadcast. */
        val clipSlug: String?,
        val sessionId: String,
    )

    /** When in a [Replay] the web player reports. */
    enum class Moment {
        /** It starts to play. */
        Start,
        /** It has played for a few seconds. */
        Seconds,
        /** Another minute of it was watched. */
        Minute,
    }

    /** How a report went. */
    sealed interface Result {
        data class Sent(val status: Int) : Result
        data class Refused(val status: Int) : Result
        /** The spade address couldn't be found, or the network failed; [host] is the one that couldn't be reached. */
        data class Failed(val reason: String, val host: String? = null) : Result
    }

    @Volatile private var spadeUrl: String? = null

    suspend fun send(watch: Watch): Result = toSpade(watch.channelLogin) { url ->
        url.post(FormBody.Builder().add("data", payload(watch)).build())
    }

    /** Reports [moment] of [replay]: at [positionSeconds] in it, after [playedSeconds] of playing. */
    suspend fun send(replay: Replay, moment: Moment, positionSeconds: Long, playedSeconds: Int): Result = toSpade(replay.channelLogin) { url ->
        url.post(FormBody.Builder().add("data", payload(replay, moment, positionSeconds, playedSeconds)).build())
    }

    /**
     * Whether reports would get through (for the Twitch check): finds the address and opens it without a report, so no
     * minute is counted. [Result.Failed] when they can't; any answer at all means they can.
     */
    suspend fun reachable(channelLogin: String): Result = toSpade(channelLogin) { it.get() }

    private suspend fun toSpade(channelLogin: String, ask: (Request.Builder) -> Request.Builder): Result {
        val url = spadeUrl ?: try {
            findSpadeUrl(channelLogin)?.also { spadeUrl = it } ?: return Result.Failed("no spade address on Twitch's page")
        } catch (e: IOException) {
            return Result.Failed("Twitch's page: ${e.message ?: "not reachable"}")
        }
        val request = ask(Request.Builder().url(url).header("User-Agent", userAgent)).build()
        // The phone's DNS first; when that can't connect (ad-blocking DNS answers spade with a blocked address), the
        // same report once more with spade looked up over HTTPS, and from then on that way for this run.
        if (!viaHttpsDns) {
            try {
                return post(http, request)
            } catch (e: IOException) {
                // Only when it never got through (no address, refused, the wrong server's certificate): a report that
                // failed later may have reached Twitch already, and a second one would count the minute twice.
                if (!neverConnected(e)) return Result.Failed(e.message ?: "not reachable", request.url.host).also { spadeUrl = null }
                viaHttpsDns = true
                onHttpsDns(e.message ?: "not reachable")
            }
        }
        return try {
            post(httpsDnsClient, request)
        } catch (e: IOException) {
            spadeUrl = null
            viaHttpsDns = false // the phone's DNS again next time (the network may have changed)
            Result.Failed("${e.message ?: "not reachable"} (also with DNS over HTTPS)", request.url.host)
        }
    }

    private suspend fun post(client: OkHttpClient, request: Request): Result = client.newCall(request).await().use {
        if (it.isSuccessful) Result.Sent(it.code) else Result.Refused(it.code).also { spadeUrl = null }
    }

    private fun neverConnected(e: IOException) =
        e is java.net.ConnectException || e is java.net.UnknownHostException || e is java.net.NoRouteToHostException ||
            e is javax.net.ssl.SSLException

    /** Reports go with spade looked up over HTTPS (see DnsOverHttps) after the phone's DNS failed to connect. */
    @Volatile private var viaHttpsDns = false
    private val httpsDnsClient by lazy { http.newBuilder().dns(DnsOverHttps(http)).build() }

    /** The channel page, then (when the address isn't in it) the settings script it links to. */
    private suspend fun findSpadeUrl(channel: String): String? {
        val page = get("$siteUrl/${channel.lowercase()}") ?: return null
        spadeUrlIn(page)?.let { return it }
        val settings = settingsScriptIn(page) ?: return null
        return get(settings)?.let(::spadeUrlIn)
    }

    private suspend fun get(url: String): String? =
        http.newCall(Request.Builder().url(url).header("User-Agent", userAgent).build()).await().use {
            if (it.isSuccessful) it.body.text() else null
        }

    companion object {
        /** twitch.tv serves its full site (with the settings script) to a desktop browser. */
        const val DESKTOP_USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"

        /** How often the web player reports. */
        const val EVERY_MS = 60_000L

        /** The form field's value: the event list as compact JSON, Base64. */
        fun payload(w: Watch): String = payload("minute-watched") {
            put("channel_id", w.channelId)
            put("broadcast_id", w.broadcastId)
            put("player", "site")
            put("user_id", w.userId)
            put("live", true)
            put("channel", w.channelLogin.lowercase())
            w.gameName?.takeIf { it.isNotEmpty() }?.let { put("game", it) }
            w.gameId?.takeIf { it.isNotEmpty() }?.let { put("game_id", it) }
        }

        /** As the other [payload], for a past broadcast or clip. */
        fun payload(r: Replay, moment: Moment, positionSeconds: Long, playedSeconds: Int): String {
            val event = when (moment) {
                Moment.Start -> "video-play"
                Moment.Seconds -> "n_second_play"
                Moment.Minute -> if (r.clipSlug != null) "clips_minute_watched" else "minute-watched"
            }
            return payload(event) {
                put("channel_id", r.channelId)
                put("player", "site")
                put("user_id", r.userId)
                put("live", false)
                put("channel", r.channelLogin.lowercase())
                put("location", "vod")
                put("content_mode", if (r.clipSlug != null) "clip" else "vod")
                put("vod_type", if (r.clipSlug != null) "clip" else "archive")
                put("vod_id", r.videoId)
                put("vod_timestamp", positionSeconds)
                put("minutes_logged", playedSeconds / 60)
                put("play_session_id", r.sessionId)
                put("logged_in", true)
                r.clipSlug?.let { put("clip_slug", it) }
                if (moment == Moment.Seconds) put("seconds_after_play", playedSeconds)
            }
        }

        private fun payload(event: String, properties: JsonObjectBuilder.() -> Unit): String {
            val json = buildJsonArray {
                addJsonObject {
                    put("event", event)
                    putJsonObject("properties", properties)
                }
            }
            return Base64.getEncoder().encodeToString(json.toString().toByteArray(Charsets.UTF_8))
        }

        private val SPADE = Regex(""""spade_?[uU]rl"\s*:\s*"(https?:[^"]+)"""")
        private val SETTINGS = Regex("""https://(?:static\.twitchcdn\.net|assets\.twitch\.tv)/config/settings\.[^"'\s]*?\.js""")

        /** The spade address in a page or script, unescaped; null when there is none. */
        fun spadeUrlIn(text: String): String? =
            SPADE.find(text)?.groupValues?.get(1)?.replace("\\/", "/")?.replace("\\u002F", "/", ignoreCase = true)

        /** The settings script a twitch.tv page loads; null when it links none. */
        fun settingsScriptIn(html: String): String? = SETTINGS.find(html)?.value
    }
}
