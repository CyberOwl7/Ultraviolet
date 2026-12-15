package app.ultraviolet.twitch.playback

import app.ultraviolet.twitch.TwitchApiException
import app.ultraviolet.twitch.TwitchJson
import app.ultraviolet.twitch.await
import app.ultraviolet.twitch.gqlRequest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.floatOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import kotlin.random.Random

/** A past broadcast, highlight or upload, ready to play: its HLS master playlist. */
data class VideoPlayback(val url: String, val authenticated: Boolean)

/** A clip's MP4 files, best first ([Quality.label] e.g. "1080p60"). */
data class ClipPlayback(val qualities: List<Quality>) {
    data class Quality(val label: String, val height: Int, val url: String)
}

sealed class VideoPlaybackException(message: String) : Exception(message) {
    /** Deleted, private, or never there. */
    class NotFound(id: String) : VideoPlaybackException("No video $id")
    /** Only the channel's subscribers may watch it (and this login isn't one, or there's no twitch.tv login). */
    class SubscribersOnly(id: String) : VideoPlaybackException("Video $id is for subscribers")
    /** Twitch asks for its integrity check, which only its own website and apps pass. */
    class IntegrityRequired(id: String) : VideoPlaybackException("Twitch asks for an integrity check to play $id")
}

/**
 * Finds what to play for a channel's videos and clips, the way Twitch's own web player does (and Xtra): a playback
 * token from Twitch's website GQL, then usher's VOD playlist (`/vod/v2/{id}.m3u8`) for videos, or the clip's MP4s
 * with the token on them. NOT an official API (see [PlaybackResolver]). With the twitch.tv login when there is one,
 * so sub-only videos play for subscribers; anonymously when Twitch won't take the login.
 */
class VideoPlaybackResolver(
    private val http: OkHttpClient,
    private val gqlUrl: String = "https://gql.twitch.tv/gql",
    private val usherUrl: String = "https://usher.ttvnw.net",
    private val webAuthToken: () -> String? = { null },
    private val random: Random = Random.Default,
) {
    private val deviceId: String = buildString {
        val chars = "abcdefghijklmnopqrstuvwxyz0123456789"
        repeat(32) { append(chars[random.nextInt(chars.length)]) }
    }

    /** Video [id]'s master playlist URL (checked: usher answers it). */
    suspend fun video(id: String): VideoPlayback {
        val (data, authenticated) = askWithLoginThenWithout(id) { auth, persisted -> videoTokenRequest(id, auth, persisted) }
        val token = data["videoPlaybackAccessToken"] as? JsonObject ?: throw VideoPlaybackException.NotFound(id)
        val value = token.string("value") ?: throw VideoPlaybackException.NotFound(id)
        val signature = token.string("signature") ?: throw VideoPlaybackException.NotFound(id)
        val url = "$usherUrl/vod/v2/$id.m3u8".toHttpUrl().newBuilder()
            .addQueryParameter("allow_source", "true")
            .addQueryParameter("allow_audio_only", "true")
            .addQueryParameter("p", random.nextInt(1_000_000, 9_999_999).toString())
            .addQueryParameter("platform", "web")
            .addQueryParameter("player_backend", "mediaplayer")
            .addQueryParameter("playlist_include_framerate", "true")
            .addQueryParameter("supported_codecs", "h265,h264")
            .addQueryParameter("sig", signature)
            .addQueryParameter("token", value)
            .build()
        http.newCall(Request.Builder().url(url).build()).await().use {
            when {
                it.isSuccessful -> return VideoPlayback(url.toString(), authenticated)
                it.code == 403 -> throw VideoPlaybackException.SubscribersOnly(id)
                it.code == 404 -> throw VideoPlaybackException.NotFound(id)
                else -> throw TwitchApiException(it.code, "Video playlist request failed")
            }
        }
    }

    /** Clip [slug]'s files, best quality first. */
    suspend fun clip(slug: String): ClipPlayback {
        val (data, _) = askWithLoginThenWithout(slug) { auth, persisted -> if (persisted) clipTokenRequest(slug, auth) else null }
        val clip = data["clip"] as? JsonObject ?: throw VideoPlaybackException.NotFound(slug)
        val token = clip["playbackAccessToken"] as? JsonObject
        val value = token?.string("value")
        val signature = token?.string("signature")
        // Newer answers group the files by aspect ratio ("assets"); older ones list them on the clip.
        val qualities = ((clip["assets"] as? JsonArray)?.firstOrNull() as? JsonObject)?.get("videoQualities") as? JsonArray
            ?: clip["videoQualities"] as? JsonArray
        val list = qualities.orEmpty().mapNotNull { q ->
            val o = q as? JsonObject ?: return@mapNotNull null
            val source = o.string("sourceURL")?.takeIf { it.startsWith("http") } ?: return@mapNotNull null
            val height = o.string("quality")?.toIntOrNull() ?: 0
            val fps = (o["frameRate"] as? JsonPrimitive)?.floatOrNull ?: 0f
            val url = if (value != null && signature != null) {
                source.toHttpUrl().newBuilder().addQueryParameter("sig", signature).addQueryParameter("token", value).build().toString()
            } else source
            ClipPlayback.Quality(if (height > 0) "${height}p" + (if (fps > 50) "60" else "") else "?", height, url)
        }.sortedByDescending { it.height }
        if (list.isEmpty()) throw VideoPlaybackException.NotFound(slug)
        return ClipPlayback(list)
    }

    /**
     * Asks with the twitch.tv login first, then without it when Twitch won't take it (expired, or an integrity check
     * only its website passes); each time the persisted query, then the written-out one (if [request] has one) when
     * Twitch no longer knows the hash. The answer's "data", and whether it was asked with the login.
     */
    private suspend fun askWithLoginThenWithout(
        id: String,
        request: (auth: String?, persisted: Boolean) -> Request?,
    ): Pair<JsonObject, Boolean> {
        val login = webAuthToken()?.takeIf { it.isNotBlank() }
        if (login != null) {
            try {
                return ask(id, login, request) to true
            } catch (e: LoginRefused) {
                // Asked again without it below.
            }
        }
        return ask(id, null, request) to false
    }

    private class LoginRefused : Exception()

    private suspend fun ask(id: String, auth: String?, request: (String?, Boolean) -> Request?): JsonObject {
        for (persisted in listOf(true, false)) {
            val call = request(auth, persisted) ?: break
            val response = http.newCall(call).await()
            val text = response.use { it.body.string() }
            val integrity = PlaybackResolver.isIntegrity(text)
            if (auth != null && (response.code == 401 || response.code == 403 || integrity)) throw LoginRefused()
            if (integrity) throw VideoPlaybackException.IntegrityRequired(id)
            if (!response.isSuccessful) throw TwitchApiException(response.code, "Playback token request failed")
            if (persisted && "PersistedQueryNotFound" in text) continue
            val root = TwitchJson.parseToJsonElement(text) as? JsonObject ?: break
            return root["data"] as? JsonObject ?: throw TwitchApiException(response.code, "Unexpected playback token response")
        }
        throw TwitchApiException(200, "Twitch no longer answers this request")
    }

    private fun videoTokenRequest(id: String, auth: String?, persisted: Boolean): Request = gqlRequest(
        gqlUrl, PlaybackResolver.WEB_PLAYER_CLIENT_ID,
        buildJsonObject {
            put("operationName", "PlaybackAccessToken")
            if (!persisted) put("query", VIDEO_TOKEN_QUERY)
            putJsonObject("variables") {
                put("login", "")
                put("isLive", false)
                put("isVod", true)
                put("vodID", id)
                put("playerType", "site")
                put("platform", "web")
            }
            if (persisted) {
                putJsonObject("extensions") {
                    putJsonObject("persistedQuery") {
                        put("version", 1)
                        put("sha256Hash", PlaybackResolver.PERSISTED_QUERY_HASH)
                    }
                }
            }
        },
        auth = auth,
        headers = mapOf("X-Device-Id" to deviceId),
    )

    private fun clipTokenRequest(slug: String, auth: String?): Request = gqlRequest(
        gqlUrl, PlaybackResolver.WEB_PLAYER_CLIENT_ID,
        buildJsonObject {
            put("operationName", "VideoAccessToken_Clip")
            putJsonObject("variables") {
                put("slug", slug)
                put("platform", "web")
                putJsonArray("supportedCodecs") { add(JsonPrimitive("AVC")) }
            }
            putJsonObject("extensions") {
                putJsonObject("persistedQuery") {
                    put("version", 1)
                    put("sha256Hash", CLIP_TOKEN_HASH)
                }
            }
        },
        auth = auth,
        headers = mapOf("X-Device-Id" to deviceId),
    )

    private fun JsonObject.string(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull

    private companion object {
        /** The website's clip token query (as Xtra sends it, 2026). */
        const val CLIP_TOKEN_HASH = "c5ca7c4143e42f257b91b97b37fbb19206460f42f564a02095bb504fd0a31af8"

        /** The VOD half of the website's PlaybackAccessToken query, for when Twitch no longer knows its hash. */
        val VIDEO_TOKEN_QUERY = """
            query PlaybackAccessToken(${'$'}login: String!, ${'$'}isLive: Boolean!, ${'$'}vodID: ID!, ${'$'}isVod: Boolean!, ${'$'}playerType: String!, ${'$'}platform: String!) {
              streamPlaybackAccessToken(channelName: ${'$'}login, params: {platform: ${'$'}platform, playerBackend: "mediaplayer", playerType: ${'$'}playerType}) @include(if: ${'$'}isLive) {
                value
                signature
              }
              videoPlaybackAccessToken(id: ${'$'}vodID, params: {platform: ${'$'}platform, playerBackend: "mediaplayer", playerType: ${'$'}playerType}) @include(if: ${'$'}isVod) {
                value
                signature
              }
            }
        """.trimIndent()
    }
}
