package app.ultraviolet.twitch.playback

import app.ultraviolet.twitch.TwitchApiException
import app.ultraviolet.twitch.TwitchJson
import app.ultraviolet.twitch.answer
import app.ultraviolet.twitch.await
import app.ultraviolet.twitch.gqlData
import app.ultraviolet.twitch.gqlQuery
import app.ultraviolet.twitch.gqlRequest
import app.ultraviolet.twitch.obj
import app.ultraviolet.twitch.playback.PlaybackResolver.Companion.putPersistedQuery
import app.ultraviolet.twitch.postGql
import app.ultraviolet.twitch.str
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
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
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import kotlin.random.Random

/** A past broadcast, highlight or upload, ready to play: its HLS master playlist. */
data class VideoPlayback(val url: String, /** What [url] answered. */ val masterPlaylist: String = "") {
    /** Twitch builds ads into (some of) its playlists: see [VideoPlaybackResolver.withoutAds]. */
    val hasAds: Boolean get() = STITCHED in masterPlaylist

    internal companion object {
        /** In the address of a playlist made for one viewer, with ads; a video's own files are listed plainly. */
        const val STITCHED = "/v1/vod/"
    }
}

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
    private val deviceId: String = PlaybackResolver.newDeviceId(random)

    /** Video [id]'s master playlist URL (checked: usher answers it). [path]: usher's, "vod" for a stream still being recorded. */
    suspend fun video(id: String, path: String = "vod/v2"): VideoPlayback {
        val data = askWithLoginThenWithout(id) { auth, persisted -> videoTokenRequest(id, auth, persisted) }
        val token = data["videoPlaybackAccessToken"] as? JsonObject ?: throw VideoPlaybackException.NotFound(id)
        val value = token.string("value") ?: throw VideoPlaybackException.NotFound(id)
        val signature = token.string("signature") ?: throw VideoPlaybackException.NotFound(id)
        val url = "$usherUrl/$path/$id.m3u8".toHttpUrl().newBuilder()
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
        val (code, text) = http.answer(Request.Builder().url(url).build())
        when (code) {
            in 200..299 -> return VideoPlayback(url.toString(), text)
            403 -> throw VideoPlaybackException.SubscribersOnly(id)
            404 -> throw VideoPlaybackException.NotFound(id)
            else -> throw TwitchApiException(code, "Video playlist request failed")
        }
    }

    /**
     * [playback] of video [id] listing the video's own files in place of the playlists Twitch builds ads into for some
     * viewers (since December 2026); others are given these files to begin with. Null when it has no such playlists,
     * or the files can't be found: then it plays as Twitch sent it. Only for a video Twitch lets this viewer watch,
     * which [playback] says. What the player loads from it goes through [mutedParts].
     *
     * The files are in the folder that the video's preview pictures are in too, a playlist for each quality.
     */
    suspend fun withoutAds(id: String, playback: VideoPlayback): VideoPlayback? {
        if (!playback.hasAds) return null
        val lines = playback.masterPlaylist.lines()
        val answer = gqlData(http.postGql(gqlUrl, PlaybackResolver.WEB_PLAYER_CLIENT_ID, gqlQuery(PICTURES_QUERY) { put("id", id) }))
        val video = answer.obj("video")?.str("seekPreviewsURL")?.substringBefore("/storyboards/", "")?.toHttpUrlOrNull() ?: return null
        val withAds = lines.indices.filter { i -> VideoPlayback.STITCHED in lines[i] && lines.getOrElse(i - 1) { "" }.startsWith("#EXT-X-STREAM-INF") }
        val files = coroutineScope {
            withAds.map { i -> async { i to foldersOf(lines[i - 1]).map { "$video/$it/index-dvr.m3u8" }.firstOrNull { isPlaylist(it) } } }.awaitAll().toMap()
        }
        if (files.values.all { it == null }) return null
        // A quality without a file of its own is left out, or the player could go over to its ads.
        val out = lines.mapIndexedNotNull { i, line ->
            when {
                i in files -> files[i]
                i + 1 in files -> line.takeIf { files[i + 1] != null }
                else -> line
            }
        }
        return playback.copy(masterPlaylist = out.joinToString("\n"))
    }

    /** Where the quality of a master playlist's [line] may be kept: under its name, the source quality as "chunked". */
    private fun foldersOf(line: String): List<String> = listOfNotNull(
        Regex("STABLE-VARIANT-ID=\"([\\w-]+)\"").find(line)?.groupValues?.get(1),
        Regex("VIDEO=\"([\\w-]+)\"").find(line)?.groupValues?.get(1),
        "chunked".takeIf { "IVS-VARIANT-SOURCE=\"source\"" in line },
    ).distinct()

    /** Whether [url] is a playlist with something in it; reads only its beginning (a long video's is large). */
    private suspend fun isPlaylist(url: String): Boolean = try {
        http.newCall(Request.Builder().url(url).build()).await { it.isSuccessful && "#EXTINF" in it.peekBody(PLAYLIST_START_BYTES).string() }
    } catch (_: IOException) {
        false
    }

    /** Clip [slug]'s files, best quality first. */
    suspend fun clip(slug: String): ClipPlayback {
        val data = askWithLoginThenWithout(slug) { auth, persisted -> if (persisted) clipTokenRequest(slug, auth) else null }
        val clip = data["clip"] as? JsonObject ?: throw VideoPlaybackException.NotFound(slug)
        val token = clip["playbackAccessToken"] as? JsonObject
        val value = token?.string("value")
        val signature = token?.string("signature")
        // Newer answers group the files by aspect ratio ("assets"); older ones list them on the clip.
        val qualities = ((clip["assets"] as? JsonArray)?.firstOrNull() as? JsonObject)?.get("videoQualities") as? JsonArray
            ?: clip["videoQualities"] as? JsonArray
        val list = qualities.orEmpty().mapNotNull { q ->
            val o = q as? JsonObject ?: return@mapNotNull null
            val source = o.string("sourceURL")?.takeIf { it.startsWith("https://") } ?: return@mapNotNull null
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
     * Twitch no longer knows the hash. The answer's "data".
     */
    private suspend fun askWithLoginThenWithout(id: String, request: (auth: String?, persisted: Boolean) -> Request?): JsonObject {
        val login = webAuthToken()?.takeIf { it.isNotBlank() }
        if (login != null) {
            try {
                return ask(id, login, request)
            } catch (e: LoginRefused) {
                // Asked again without it below.
            }
        }
        return ask(id, null, request)
    }

    private class LoginRefused : Exception()

    private suspend fun ask(id: String, auth: String?, request: (String?, Boolean) -> Request?): JsonObject {
        for (persisted in listOf(true, false)) {
            val call = request(auth, persisted) ?: break
            val (code, text) = http.answer(call)
            val integrity = PlaybackResolver.isIntegrity(text)
            if (auth != null && (code == 401 || code == 403 || integrity)) throw LoginRefused()
            if (integrity) throw VideoPlaybackException.IntegrityRequired(id)
            if (code !in 200..299) throw TwitchApiException(code, "Playback token request failed")
            if (persisted && "PersistedQueryNotFound" in text) continue
            val root = TwitchJson.parseToJsonElement(text) as? JsonObject ?: break
            return root["data"] as? JsonObject ?: throw TwitchApiException(code, "Unexpected playback token response")
        }
        throw TwitchApiException(200, "Twitch no longer answers this request")
    }

    private fun videoTokenRequest(id: String, auth: String?, persisted: Boolean): Request = gqlRequest(
        gqlUrl, PlaybackResolver.WEB_PLAYER_CLIENT_ID,
        PlaybackResolver.tokenRequestBody(login = "", vodId = id, PlayerIdentity("site", "web"), persisted),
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
            putPersistedQuery(CLIP_TOKEN_HASH)
        },
        auth = auth,
        headers = mapOf("X-Device-Id" to deviceId),
    )

    private fun JsonObject.string(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull

    companion object {
        /**
         * A video's own media [playlist] names parts Twitch muted (for their music) by the files with the sound, which
         * it gives nobody: here with the muted ones.
         */
        fun mutedParts(playlist: String): String = playlist.replace("-unmuted.", "-muted.")

        private const val PICTURES_QUERY = "query(\$id: ID!) { video(id: \$id) { seekPreviewsURL } }"
        private const val PLAYLIST_START_BYTES = 4_096L

        /** The website's clip token query (as Xtra sends it, 2026). */
        private const val CLIP_TOKEN_HASH = "c5ca7c4143e42f257b91b97b37fbb19206460f42f564a02095bb504fd0a31af8"
    }
}
