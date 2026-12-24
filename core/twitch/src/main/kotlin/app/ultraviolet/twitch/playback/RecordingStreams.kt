package app.ultraviolet.twitch.playback

import app.ultraviolet.twitch.TwitchApiException
import app.ultraviolet.twitch.answer
import app.ultraviolet.twitch.gqlData
import app.ultraviolet.twitch.gqlQuery
import app.ultraviolet.twitch.obj
import app.ultraviolet.twitch.objects
import app.ultraviolet.twitch.postGql
import app.ultraviolet.twitch.str
import kotlinx.serialization.json.put
import okhttp3.OkHttpClient
import okhttp3.Request

/** The newest part of a live stream's recording, in the quality called [quality]. */
data class RecordingWindow(val window: CopyWindow, val quality: String)

/**
 * The recording Twitch makes of a stream while it is live (the video that is on the channel's page afterwards; most
 * channels have it on). It has no ads in it and grows by 10 s at a time, its newest part ending 4 to 14 s behind the
 * stream: what a break can go on with when no live copy of the stream comes without ads.
 *
 * Only what the viewer may watch anyway: a recording Twitch keeps for subscribers isn't there for others.
 */
class RecordingStreams(
    private val http: OkHttpClient,
    private val videos: VideoPlaybackResolver,
    private val gqlUrl: String = "https://gql.twitch.tv/gql",
    private val clock: () -> Long = System::currentTimeMillis,
) {
    /** [variants]: none if the channel has no recording that can be used. */
    private class Found(val login: String, val variants: List<Variant>, val at: Long)

    @Volatile private var found: Found? = null

    /** The newest part of [login]'s recording in the quality closest to [target], or null if there is none to use. */
    suspend fun newest(login: String, target: Variant?): RecordingWindow? {
        val name = login.lowercase()
        val known = found?.takeIf { it.login == name && clock() - it.at < (if (it.variants.isEmpty()) NONE_FOR_MS else KEPT_MS) }
            ?: Found(name, find(name), clock()).also { found = it }
        val variant = MasterPlaylist.closest(known.variants, target) ?: return null
        val (code, text) = http.answer(Request.Builder().url(variant.uri).build())
        if (code !in 200..299) {
            found = null
            throw TwitchApiException(code, "Recording playlist request failed")
        }
        if ("#EXT-X-ENDLIST" in text) return null // the stream is over
        val window = AdFilter.liveWindow(text, variant.uri)
        return RecordingWindow(window.copy(segments = window.segments.takeLast(NEWEST), prefetch = emptyList(), recording = true), variant.name)
    }

    private suspend fun find(login: String): List<Variant> {
        val answer = gqlData(http.postGql(gqlUrl, PlaybackResolver.WEB_PLAYER_CLIENT_ID, gqlQuery(QUERY) { put("login", login) }))
        val video = answer.obj("user")?.obj("videos")?.objects("edges")?.firstOrNull()?.obj("node") ?: return emptyList()
        // "RECORDED": an earlier stream's.
        val id = video.str("id")?.takeIf { video.str("status") == "RECORDING" } ?: return emptyList()
        val playback = try {
            videos.video(id, path = "vod")
        } catch (_: VideoPlaybackException) {
            return emptyList()
        }
        // Playlists made for one viewer (/v1/) are the ones that can have ads stitched in.
        return MasterPlaylist.parse(playback.masterPlaylist, playback.url).filterNot { "/v1/" in it.uri }
    }

    private companion object {
        const val QUERY = "query(\$login: String!) { user(login: \$login) { videos(first: 1, type: ARCHIVE, sort: TIME) { edges { node { id status } } } } }"
        /** The segments looked at: more than ever come new between two reads. */
        const val NEWEST = 6
        const val KEPT_MS = 30 * 60_000L
        /** A stream that has just started may get its recording a little later. */
        const val NONE_FOR_MS = 60_000L
    }
}
