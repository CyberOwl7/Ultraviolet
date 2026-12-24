package app.ultraviolet.playback

import app.ultraviolet.twitch.FakeBroadcast
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import java.util.Collections

/**
 * Twitch in memory: every player type that asks for the stream gets a session of its own (its token's signature is
 * the type), whose playlists come from [playlistOf]. The channel's recording, if it has one, is [recording].
 */
class FakeTwitchCopies(private val recording: () -> String? = { null }, private val playlistOf: (type: String) -> String?) : Interceptor {
    val http: OkHttpClient = OkHttpClient.Builder().addInterceptor(this).build()
    /** What was asked for: "token embed", "master embed", "playlist embed", "file live-3.ts". */
    val requests: MutableList<String> = Collections.synchronizedList(mutableListOf())

    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        val url = request.url
        val body = when {
            url.host == "gql.twitch.tv" -> {
                val sent = Buffer().also { request.body?.writeTo(it) }.readUtf8()
                if ("videos(first" in sent) return respond(request, 200, """{"data":{"user":{"videos":{"edges":[${if (recording() == null) "" else RECORDED_NOW}]}}}}""")
                if ("\"vodID\":\"77\"" in sent) return respond(request, 200, """{"data":{"videoPlaybackAccessToken":{"value":"v","signature":"s"}}}""")
                val type = Regex("\"playerType\":\"([a-z-]+)\"").find(sent)?.groupValues?.get(1) ?: "x"
                requests += "token $type"
                """{"data":{"streamPlaybackAccessToken":{"value":"{}","signature":"$type","authorization":{"isForbidden":false}}}}"""
            }
            url.encodedPath == "/vod/77.m3u8" -> master("recorded")
            url.encodedPath.startsWith("/recorded/") && url.encodedPath.endsWith(".m3u8") -> recording()
            url.host == "usher.ttvnw.net" -> url.queryParameter("sig")!!.let {
                requests += "master $it"
                master(it)
            }
            url.encodedPath.endsWith(".m3u8") -> {
                requests += "playlist ${url.pathSegments[0]}"
                playlistOf(url.pathSegments[0])
            }
            else -> null.also { requests += "file ${url.pathSegments.last()}" }
        }
        return respond(request, if (body == null) 404 else 200, body.orEmpty())
    }

    private fun respond(request: Request, code: Int, body: String) = Response.Builder()
        .request(request).protocol(Protocol.HTTP_1_1).code(code).message("x").body(body.toResponseBody()).build()

    companion object {
        const val MAIN_MASTER = "https://usher.ttvnw.net/api/channel/hls/someone.m3u8?sig=main"

        private const val RECORDED_NOW = """{"node":{"id":"77","status":"RECORDING"}}"""

        fun mediaUrl(type: String) = "https://cdn.example/$type/720p.m3u8"

        fun master(type: String) = "#EXTM3U\n" +
            "#EXT-X-MEDIA:TYPE=VIDEO,GROUP-ID=\"720p30\",NAME=\"720p\"\n" +
            "#EXT-X-STREAM-INF:BANDWIDTH=3000000,RESOLUTION=1280x720,VIDEO=\"720p30\"\n${mediaUrl(type)}\n"
    }
}

/** What a player is given over a series of media playlists: each segment once, in order, as Media3 reads them (by number). */
class SegmentLog {
    private val byNumber = java.util.TreeMap<Long, String>()

    fun read(playlist: String) {
        var number = Regex("#EXT-X-MEDIA-SEQUENCE:(\\d+)").find(playlist)!!.groupValues[1].toLong()
        var empty = false
        for (line in playlist.lines()) when {
            line == "#EXT-X-GAP" -> empty = true
            line.isBlank() || line.startsWith("#") -> Unit
            else -> {
                byNumber.putIfAbsent(number++, if (empty) EMPTY else line)
                empty = false
            }
        }
    }

    val uris: List<String> get() = byNumber.values.filter { it != EMPTY }
    val numbers: List<Long> get() = byNumber.keys.toList()
    /** Which moments of the broadcast; null for an ad. */
    val moments: List<Long?> get() = uris.map(FakeBroadcast::liveNumber)

    private companion object {
        /** A segment that says itself that nothing is in it (AdSplicer.PULSE_MS). */
        const val EMPTY = ""
    }
}
