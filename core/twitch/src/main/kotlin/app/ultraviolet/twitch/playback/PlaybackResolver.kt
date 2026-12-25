package app.ultraviolet.twitch.playback

import app.ultraviolet.twitch.TwitchApiException
import app.ultraviolet.twitch.TwitchJson
import app.ultraviolet.twitch.await
import app.ultraviolet.twitch.gql.IntegrityToken
import app.ultraviolet.twitch.gqlRequest
import app.ultraviolet.twitch.text
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import okhttp3.Credentials
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Proxy
import kotlin.random.Random
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Where to play a live channel from: an HLS master playlist with every quality Twitch offers. */
data class LivePlayback(
    val login: String,
    val masterPlaylistUrl: String,
    val masterPlaylist: String = "",
    /** The token was issued for the user's twitch.tv login (Turbo / subscriptions apply). */
    val authenticated: Boolean = false,
    /** The playlist came from a third-party proxy. */
    val viaProxy: Boolean = false,
    /** What the access token says (expiry, subscriber / Turbo, ads); empty for a proxy's playlist. */
    val token: AccessTokenInfo = AccessTokenInfo(),
    /** The twitch.tv login was sent but Twitch didn't take it (the stream is anonymous), and why; null otherwise. */
    val loginRefusal: LoginRefusal? = null,
) {
    /** Ad-free for this viewer according to Twitch (only ever for a token issued to the twitch.tv login). */
    val adFree: AdFreeReason? get() = if (authenticated) token.adFree else null

    val variants: List<Variant> get() = MasterPlaylist.parse(masterPlaylist, masterPlaylistUrl)
}

/** Why Twitch didn't take the twitch.tv login for a stream, so it was asked for anonymously instead. */
enum class LoginRefusal {
    /** HTTP 401: the token is no longer valid (logged out on twitch.tv, password changed, expired). */
    Expired,
    /** Twitch wants an integrity check for this login, which only its own website and apps can pass. */
    Integrity,
    /** Any other refusal (HTTP 403, an error in the answer). */
    Other,
    /** Not sent: the token was asked for through the user's token proxy, which never gets the login. */
    TokenProxy,
}

/**
 * Which Twitch player asks for the stream, and as whom. Twitch decides about ads by this. [signedIn]: with the user's
 * twitch.tv login if there is one (false: always as a visitor, on another device ID than the login's). [deviceId]:
 * a device ID is sent along.
 */
data class PlayerIdentity(
    val playerType: String,
    val platform: String,
    val signedIn: Boolean = true,
    val deviceId: Boolean = true,
)

/** How the stream's access token and playlist are asked for. */
sealed interface TokenStyle {
    /** Ultraviolet's own: the embedded player and usher's playlist with the web player's parameters. */
    data object Ultraviolet : TokenStyle

    /**
     * As Xtra asks (a test option): the website's "site" player for the main stream, AV1 as well if [av1] (Twitch
     * doesn't serve it at the moment), usher's v2 playlist with Xtra's parameters, and a token Twitch forbids for the twitch.tv login asked
     * for again without it. With [tokenProxy], the token request (never the login, never the video) goes through
     * that HTTP proxy, as Xtra's "proxy the playback access token" does.
     */
    data class Experimental(
        val av1: Boolean = false,
        val tokenProxy: HttpProxy? = null,
    ) : TokenStyle {
        val codecs: List<String> get() = if (av1) listOf("av1") + PlaybackResolver.DEFAULT_CODECS else PlaybackResolver.DEFAULT_CODECS
    }
}

/**
 * Where automatic integrity tokens come from: Twitch's own page, loaded out of sight. Used for the stream token (either
 * [TokenStyle]) and the follow, claim and redeem mutations. [signedIn] is for a request sent with the twitch.tv login
 * (Twitch ties the token to the account it was made for); otherwise an anonymous page's.
 */
interface IntegrityGrab {
    /** The user's switch (read at each request); while off, nothing is sent or grabbed. */
    val enabled: Boolean

    /** A token grabbed earlier and still usable, sent with the first request; null when there is none. */
    fun cached(signedIn: Boolean): IntegrityToken?

    /**
     * A new token from Twitch's page for [channel], or its front page when null (it replaces the cached one); null
     * when none came.
     */
    suspend fun grab(channel: String?, signedIn: Boolean): IntegrityToken?
}

/** An HTTP proxy, with an optional Basic login for it. */
data class HttpProxy(val host: String, val port: Int, val user: String? = null, val password: String? = null) {
    override fun toString() = "HttpProxy($host:$port, login ${!user.isNullOrEmpty()})"

    companion object {
        fun isValid(host: String, port: Int?): Boolean =
            host.isNotBlank() && host.none { it.isWhitespace() || it == '/' } && port != null && port in 1..65535
    }
}

sealed class PlaybackException(message: String) : Exception(message) {
    class Offline(login: String) : PlaybackException("$login is offline")
    class NotFound(val login: String) : PlaybackException("No channel called $login")
    class Forbidden(val reason: String) : PlaybackException("Twitch refused playback: $reason")
    class ProxyFailed(val reason: String) : PlaybackException("Proxy failed: $reason")
    /**
     * Twitch refused even the anonymous playback token with "failed integrity check": only its own website and apps
     * can play this stream right now. Not a network blip, so retrying at once won't help; hand the user to twitch.tv.
     */
    class IntegrityRequired(login: String) : PlaybackException("Twitch asks for an integrity check to play $login")
}

/**
 * Finds the HLS stream of a live channel the way Twitch's own web player does, so it can be played natively with
 * ExoPlayer instead of in the embed player.
 *
 * NOT an official API: it uses Twitch's internal GraphQL endpoint with the web player's public client ID (as
 * Streamlink and other third-party players do). Twitch can change or block it at any time; when that happens, only
 * this file should need to change. It does not touch ads: they play as Twitch serves them.
 */
class PlaybackResolver(
    private val http: OkHttpClient,
    private val gqlUrl: String = "https://gql.twitch.tv/gql",
    private val usherUrl: String = "https://usher.ttvnw.net",
    private val webClientId: String = WEB_PLAYER_CLIENT_ID,
    private val random: Random = Random.Default,
    /**
     * The user's twitch.tv web login token (the "auth-token" cookie), if they gave one: sent as Twitch's own player
     * does, so Turbo and channel subscriptions make streams ad-free. Only ever sent to [gqlUrl].
     */
    private val webAuthToken: () -> String? = { null },
    /** Read at each [live] call, so a change applies to the next stream. */
    private val tokenStyle: () -> TokenStyle = { TokenStyle.Ultraviolet },
    /** Automatic integrity tokens, while [IntegrityGrab.enabled]; without one, nothing is grabbed. */
    private val integrityGrab: IntegrityGrab? = null,
) {
    /** A device ID like the web player's (32 lowercase letters/digits), the same for every request of this run. */
    private val deviceId: String = newDeviceId(random)

    /** The one of requests made as a visitor although there is a login ([PlayerIdentity.signedIn] false). */
    private val visitorDeviceId: String = newDeviceId(random)

    /** There is a twitch.tv login to ask with. */
    val hasLogin: Boolean get() = !webAuthToken().isNullOrBlank()

    /** When Twitch last wouldn't answer [DEFAULT_PLAYER] (System.nanoTime), if it did: see [live]. */
    @Volatile private var defaultRefusedAt: Long? = null

    /**
     * [login]'s live stream. Asked as [player], or by default as [DEFAULT_PLAYER]; when Twitch won't answer that one
     * as the user, as [FALLBACK_PLAYER] (and for [DEFAULT_REFUSED_MS] only as that).
     */
    suspend fun live(
        login: String,
        /** Null: the [TokenStyle]'s codecs. */
        codecs: List<String>? = null,
        /** Null: the main stream's player for the [TokenStyle] (backup copies name theirs). */
        player: PlayerIdentity? = null,
    ): LivePlayback {
        val name = login.lowercase()
        val style = tokenStyle()
        if (player != null) return live(name, codecs, player, style)
        if (style is TokenStyle.Experimental) return live(name, codecs, EXPERIMENTAL_PLAYER, style)
        val refusedAt = defaultRefusedAt
        if (refusedAt != null && System.nanoTime() - refusedAt < DEFAULT_REFUSED_MS * 1_000_000) return live(name, codecs, FALLBACK_PLAYER, style)
        try {
            return live(name, codecs, DEFAULT_PLAYER, style, firstTry = true)
        } catch (e: PlaybackException.Offline) {
            throw e
        } catch (_: AuthRejected) {
            defaultRefusedAt = System.nanoTime()
        } catch (_: PlaybackException.IntegrityRequired) {
            defaultRefusedAt = System.nanoTime()
        } catch (_: PlaybackException) {
        } catch (_: TwitchApiException) {
        }
        // Whatever else went wrong was about that player if this one works.
        return live(name, codecs, FALLBACK_PLAYER, style).also { defaultRefusedAt = System.nanoTime() }
    }

    /** [firstTry]: another player is asked next, so a refusal is just thrown (AuthRejected: of the login). */
    private suspend fun live(name: String, codecs: List<String>?, player: PlayerIdentity, style: TokenStyle, firstTry: Boolean = false): LivePlayback {
        val experimental = style as? TokenStyle.Experimental
        val asked = codecs ?: experimental?.codecs ?: DEFAULT_CODECS
        val token = accessToken(name, player, style, firstTry = firstTry)
        val url = if (experimental != null) {
            "$usherUrl/api/v2/channel/hls/$name.m3u8".toHttpUrl().newBuilder()
                .addQueryParameter("allow_source", "true")
                .addQueryParameter("allow_audio_only", "true")
                .addQueryParameter("fast_bread", "true")
                .addQueryParameter("p", random.nextInt(9_999_999).toString())
                .apply { if (asked.any { it.equals("av1", ignoreCase = true) }) addQueryParameter("platform", "web") }
                .addQueryParameter("sig", token.signature)
                .addQueryParameter("supported_codecs", asked.joinToString(","))
                .addQueryParameter("token", token.value)
                .build()
        } else {
            "$usherUrl/api/channel/hls/$name.m3u8".toHttpUrl().newBuilder()
                .addQueryParameter("sig", token.signature)
                .addQueryParameter("token", token.value)
                .addQueryParameter("allow_source", "true")
                .addQueryParameter("allow_audio_only", "true")
                .addQueryParameter("fast_bread", "true")
                .addQueryParameter("playlist_include_framerate", "true")
                .addQueryParameter("player_backend", "mediaplayer")
                .addQueryParameter("supported_codecs", asked.joinToString(","))
                .addQueryParameter("p", random.nextInt(1_000_000, 9_999_999).toString())
                // Another device's player: usher hears which one, too.
                .apply { if (player.platform != "web") addQueryParameter("player_type", player.playerType) }
                .build()
        }
        // Usher answers 404 while the channel is offline; check before handing the URL to the player.
        val response = http.newCall(Request.Builder().url(url).build()).await()
        response.use {
            when {
                it.isSuccessful -> return LivePlayback(
                    name, url.toString(), it.text(), token.authenticated, token = AccessTokenInfo.parse(token.value),
                    loginRefusal = token.refusal,
                )
                it.code == 404 -> throw PlaybackException.Offline(name)
                it.code == 403 -> throw PlaybackException.Forbidden(it.text().take(200))
                else -> throw TwitchApiException(it.code, "Stream playlist request failed")
            }
        }
    }

    private suspend fun Response.text(): String = withContext(Dispatchers.IO) { body.text() }

    private data class AccessToken(val value: String, val signature: String, val authenticated: Boolean, val refusal: LoginRefusal?)

    /**
     * The master playlist from a third-party proxy: [template] is an https URL with `$channel` where the channel
     * name goes (e.g. `https://proxy.example/live/$channel?allow_source=true`). Only the channel name is sent: no
     * login, no Twitch tokens. Throws [PlaybackException.ProxyFailed] (or Offline on 404) so the caller can fall
     * back to Twitch directly.
     */
    suspend fun liveViaProxy(login: String, template: String): LivePlayback {
        val name = login.lowercase()
        require(isValidProxyTemplate(template)) { "Proxy URL must start with https:// and contain \$channel" }
        val url = template.trim().replace("\$channel", name)
        val response = try {
            proxyHttp.newCall(Request.Builder().url(url).build()).await()
        } catch (e: java.io.IOException) {
            throw PlaybackException.ProxyFailed(e.message ?: "not reachable")
        }
        response.use {
            if (it.code == 404) throw PlaybackException.Offline(name)
            if (!it.isSuccessful) throw PlaybackException.ProxyFailed("HTTP ${it.code}")
            val text = it.text()
            if (!text.trimStart().startsWith("#EXTM3U") || "#EXT-X-STREAM-INF" !in text) {
                throw PlaybackException.ProxyFailed("didn't return a stream playlist")
            }
            return LivePlayback(name, url, text, viaProxy = true)
        }
    }

    /** The client for the token proxy, kept while its settings stay the same. */
    @Volatile private var proxied: Pair<HttpProxy, OkHttpClient>? = null

    private fun clientFor(proxy: HttpProxy): OkHttpClient {
        proxied?.takeIf { it.first == proxy }?.let { return it.second }
        return http.newBuilder()
            .proxy(Proxy(Proxy.Type.HTTP, InetSocketAddress.createUnresolved(proxy.host, proxy.port)))
            .apply {
                val user = proxy.user
                if (!user.isNullOrEmpty()) {
                    proxyAuthenticator { _, response ->
                        if (response.request.header("Proxy-Authorization") != null) null
                        else response.request.newBuilder()
                            .header("Proxy-Authorization", Credentials.basic(user, proxy.password.orEmpty()))
                            .build()
                    }
                }
            }
            .build()
            .also { proxied = proxy to it }
    }

    /** No cookies, no redirects to other schemes; only what the proxy needs to answer. */
    private val proxyHttp: OkHttpClient = http.newBuilder()
        .followSslRedirects(false)
        .callTimeout(java.time.Duration.ofSeconds(10))
        .build()

    private suspend fun accessToken(
        login: String,
        player: PlayerIdentity,
        style: TokenStyle,
        useLogin: Boolean = true,
        firstTry: Boolean = false,
    ): AccessToken {
        // Like Twitch's own player: the persisted (hashed) query first, the full query text if Twitch no longer
        // knows that hash. With the user's twitch.tv login if there is one; anonymously if Twitch won't take it
        // (expired, or it asks for an integrity check only its website can pass).
        val proxy = (style as? TokenStyle.Experimental)?.tokenProxy
        val webLogin = webAuthToken()?.takeIf { it.isNotBlank() && player.signedIn }
        val auth = if (useLogin && proxy == null) webLogin else null
        var authenticated = auth != null
        var refusal: LoginRefusal? = if (proxy != null && webLogin != null) LoginRefusal.TokenProxy else null
        val grab = integrityGrab?.takeIf { it.enabled }
        val data = try {
            ask(login, player, auth, proxy, grab, mayGrab = !firstTry)
        } catch (e: AuthRejected) {
            // An expired login is expired for every player.
            if (firstTry && e.reason != LoginRefusal.Expired) throw e
            authenticated = false
            refusal = e.reason
            ask(login, player, null, proxy, grab, mayGrab = !firstTry)
        } ?: throw TwitchApiException(200, "Unexpected playback token response")
        val token = data["streamPlaybackAccessToken"] as? JsonObject ?: throw PlaybackException.NotFound(login)
        val verdict = token["authorization"] as? JsonObject
        if (verdict != null && verdict["isForbidden"]?.jsonPrimitive?.boolean == true) {
            // Xtra asks once more without the login when Twitch forbids the token issued for it.
            if (style is TokenStyle.Experimental && authenticated) {
                return accessToken(login, player, style, useLogin = false).copy(refusal = LoginRefusal.Other)
            }
            throw PlaybackException.Forbidden(verdict["forbiddenReasonCode"]?.jsonPrimitive?.contentOrNull ?: "unknown")
        }
        return AccessToken(
            token["value"]?.jsonPrimitive?.contentOrNull ?: throw PlaybackException.NotFound(login),
            token["signature"]?.jsonPrimitive?.contentOrNull ?: throw PlaybackException.NotFound(login),
            authenticated,
            refusal,
        )
    }

    /**
     * The token request (persisted query, then the full one). With [grab]: a still-usable grabbed integrity token
     * goes along from the start, and ([mayGrab]) an integrity refusal is asked once more with a freshly grabbed one.
     */
    private suspend fun ask(
        login: String,
        player: PlayerIdentity,
        auth: String?,
        proxy: HttpProxy?,
        grab: IntegrityGrab?,
        mayGrab: Boolean,
    ): JsonObject? {
        suspend fun tokenWith(integrity: IntegrityToken?) = gql(login, player, persisted = true, auth, proxy, integrity)
            ?: gql(login, player, persisted = false, auth, proxy, integrity)
        val signedIn = auth != null
        return try {
            tokenWith(grab?.cached(signedIn))
        } catch (e: Exception) {
            val integrityRefusal = (e is AuthRejected && e.reason == LoginRefusal.Integrity) || e is PlaybackException.IntegrityRequired
            if (grab == null || !mayGrab || !integrityRefusal) throw e
            tokenWith(grab.grab(login, signedIn) ?: throw e)
        }
    }

    /** Twitch didn't take the twitch.tv login: ask again anonymously. */
    private class AuthRejected(val reason: LoginRefusal) : Exception()

    /** The response's "data", or null when the persisted query isn't known (retry with the full query). */
    private suspend fun gql(
        login: String,
        player: PlayerIdentity,
        persisted: Boolean,
        auth: String?,
        proxy: HttpProxy?,
        integrity: IntegrityToken? = null,
    ): JsonObject? {
        // An integrity token is bound to the page's client, device ID and user agent: those go with it.
        val request = gqlRequest(
            gqlUrl, integrity?.clientId ?: webClientId, tokenRequestBody(login, vodId = null, player, persisted), auth = auth,
            headers = deviceHeaders(player) + integrity?.headers().orEmpty(),
        )
        val response = if (proxy == null) {
            http.newCall(request).await()
        } else {
            try {
                clientFor(proxy).newCall(request).await()
            } catch (e: IOException) {
                throw PlaybackException.ProxyFailed("token proxy: ${e.message ?: "not reachable"}")
            }
        }
        val text = response.use { it.text() }
        if (proxy != null && response.code == 407) throw PlaybackException.ProxyFailed("token proxy refused its login")
        val integrity = isIntegrity(text)
        if (auth != null && (response.code == 401 || response.code == 403)) {
            throw AuthRejected(
                when {
                    integrity -> LoginRefusal.Integrity
                    response.code == 401 -> LoginRefusal.Expired
                    else -> LoginRefusal.Other
                },
            )
        }
        if (auth == null && integrity && response.code in 400..499) throw PlaybackException.IntegrityRequired(login)
        if (!response.isSuccessful) throw TwitchApiException(response.code, "Playback token request failed")
        val root = TwitchJson.parseToJsonElement(text).jsonObject
        // The embedded player's answer sometimes comes without the wrapping "data".
        val data = root["data"] as? JsonObject ?: root.takeIf { it["streamPlaybackAccessToken"] is JsonObject }
        val refused = root["errors"] != null && (data == null || data["streamPlaybackAccessToken"] !is JsonObject) &&
            "PersistedQueryNotFound" !in text
        if (refused && auth != null) throw AuthRejected(if (integrity) LoginRefusal.Integrity else LoginRefusal.Other)
        // Without the login there is nothing else to try: say so, rather than "no such channel".
        if (refused && integrity) throw PlaybackException.IntegrityRequired(login)
        if (data == null && persisted && "PersistedQueryNotFound" in text) return null
        return data ?: throw TwitchApiException(response.code, "Unexpected playback token response")
    }

    private fun deviceHeaders(player: PlayerIdentity): Map<String, String> = when {
        !player.deviceId -> emptyMap()
        !player.signedIn && hasLogin -> mapOf("X-Device-Id" to visitorDeviceId)
        else -> mapOf("X-Device-Id" to deviceId)
    }

    companion object {
        /**
         * The player the main stream is requested as: the one embedded in other websites, without a device ID. Twitch
         * starts a stream asked for like this with ads far less often than one asked for as its own website or
         * popout player (Purple AdBlock's measurements of December 2026, B-076: 0 of 221 loads one afternoon and 5 of 32
         * that evening; signed out, up to half of the others), except while a channel gives everyone ads at the start.
         */
        val DEFAULT_PLAYER = PlayerIdentity("embed", "web", deviceId = false)

        /**
         * Asked when Twitch won't answer [DEFAULT_PLAYER]. "popout" rather than the website's "site", as the
         * TwitchAdSolutions `vaft` script does (its ForceAccessTokenPlayerType): it is served fewer ads.
         */
        val FALLBACK_PLAYER = PlayerIdentity("popout", "web")

        /** How long [DEFAULT_PLAYER] isn't asked again after it was refused. */
        const val DEFAULT_REFUSED_MS = 30 * 60_000L

        /** Codecs every stream is asked for: H.265 (Twitch's Enhanced Broadcasting) where the channel has it, H.264 always. */
        val DEFAULT_CODECS = listOf("h265", "h264")

        /** The main stream's player with [TokenStyle.Experimental]: the website's, as Xtra asks by default. */
        val EXPERIMENTAL_PLAYER = PlayerIdentity("site", "web")

        /**
         * Players tried, likeliest first, for an ad-free backup copy of a stream during an ad break (see
         * BackupStreams). Which of them Twitch serves without ads changes over time and with the account; the app
         * remembers the last one that worked.
         *
         * As a visitor: the popout player and the one of a PlayStation. On Twitch on December 24 2026 these hardly ever
         * had ads, while every kind of phone player got those of every break (docs/ad-blocking.md, "Measured"). The
         * embedded player is as good, but most likely what the main stream is ([DEFAULT_PLAYER]), so it comes after them.
         * [signedIn] (there is a login): Twitch's Android app first. With an account the phone apps were clean at 26 of 27
         * mid-rolls in Purple AdBlock's measurements of the same month, where every web player got the ads; on other
         * accounts all signed-in copies had them. So one signed-in and two visitors are asked first. "site" on Android has
         * the stream's own qualities, the preview player and picture-by-picture 360p at most.
         * [streamStart]: the ads are those a stream starts with; a PlayStation's copy has the fewest of these.
         */
        fun backupPlayers(signedIn: Boolean, streamStart: Boolean = false): List<PlayerIdentity> {
            val androidPreview = PlayerIdentity("autoplay", "android", signedIn = false)
            val embed = PlayerIdentity("embed", "web", signedIn = false, deviceId = false)
            val popout = PlayerIdentity("popout", "web", signedIn = false)
            val android = PlayerIdentity("site", "android", signedIn = signedIn)
            val ios = PlayerIdentity("site", "ios", signedIn = signedIn)
            val small = PlayerIdentity("picture-by-picture", "web", signedIn = signedIn)
            val playStation = PlayerIdentity("site", "ps4", signedIn = false)
            val players =
                if (signedIn) listOf(android, popout, playStation, embed, androidPreview, ios, small, PlayerIdentity("autoplay", "android"))
                else listOf(popout, playStation, embed, android, ios, androidPreview, small)
            return if (streamStart) (listOf(playStation) + players).distinct() else players
        }

        /** Twitch web player's persisted PlaybackAccessToken query (as used by TwitchAdSolutions, 2026-03). */
        internal const val PERSISTED_QUERY_HASH = "ed230aa1e33e07eebb8928504583da78a5173989fadfb1ac94be06a04f3cdbe9"

        /** Twitch's "failed integrity check" / `IntegrityCheckFailed` refusal, in a response body. */
        fun isIntegrity(text: String): Boolean = text.contains("integrity", ignoreCase = true)

        fun isValidProxyTemplate(template: String): Boolean {
            val t = template.trim()
            return t.startsWith("https://", ignoreCase = true) && "\$channel" in t && t.length > "https://\$channel".length
        }

        /** The public client ID of Twitch's own web player. */
        const val WEB_PLAYER_CLIENT_ID = "kimne78kx3ncx6brgo4mv6wki5h1ko"

        /** A device ID as the web player makes one: 32 lowercase letters/digits. */
        internal fun newDeviceId(random: Random): String = buildString {
            val chars = "abcdefghijklmnopqrstuvwxyz0123456789"
            repeat(32) { append(chars[random.nextInt(chars.length)]) }
        }

        /**
         * The web player's request for the playback token of [login]'s live stream, or of the video [vodId] when given:
         * by the query's hash ([persisted]), or written out for when Twitch no longer knows that.
         */
        internal fun tokenRequestBody(login: String, vodId: String?, player: PlayerIdentity, persisted: Boolean): JsonObject = buildJsonObject {
            put("operationName", "PlaybackAccessToken")
            if (!persisted) put("query", QUERY)
            putJsonObject("variables") {
                put("login", login)
                put("isLive", vodId == null)
                put("isVod", vodId != null)
                put("vodID", vodId.orEmpty())
                put("playerType", player.playerType)
                put("platform", player.platform)
            }
            if (persisted) putPersistedQuery(PERSISTED_QUERY_HASH)
        }

        internal fun JsonObjectBuilder.putPersistedQuery(hash: String) {
            putJsonObject("extensions") {
                putJsonObject("persistedQuery") {
                    put("version", 1)
                    put("sha256Hash", hash)
                }
            }
        }

        private val QUERY = """
            query PlaybackAccessToken(${'$'}login: String!, ${'$'}isLive: Boolean!, ${'$'}vodID: ID!, ${'$'}isVod: Boolean!, ${'$'}playerType: String!, ${'$'}platform: String!) {
              streamPlaybackAccessToken(channelName: ${'$'}login, params: {platform: ${'$'}platform, playerBackend: "mediaplayer", playerType: ${'$'}playerType}) @include(if: ${'$'}isLive) {
                value signature authorization { isForbidden forbiddenReasonCode } __typename
              }
              videoPlaybackAccessToken(id: ${'$'}vodID, params: {platform: ${'$'}platform, playerBackend: "mediaplayer", playerType: ${'$'}playerType}) @include(if: ${'$'}isVod) {
                value signature __typename
              }
            }
        """.trimIndent()
    }
}
