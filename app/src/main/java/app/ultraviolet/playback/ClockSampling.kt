package app.ultraviolet.playback

import app.ultraviolet.twitch.playback.ServerClock
import okhttp3.Interceptor
import okhttp3.Response

/**
 * Feeds [ServerClock] from Twitch responses that are generated fresh for each request: master playlists from
 * usher (their `SERVER-TIME`, accurate to 10 ms), media playlists and GraphQL answers (their `Date` header).
 * Video segments are left out: CDN caches hand them out with the `Date` of when they were first made, which would
 * make the phone's clock look wrong. Proxies are left out too; their clocks say nothing about Twitch's.
 */
class ClockSampling(private val clock: ServerClock) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val response = chain.proceed(chain.request())
        runCatching { sample(response) }
        return response
    }

    private fun sample(response: Response) {
        val url = response.request.url
        val host = url.host
        val fresh = host == "gql.twitch.tv" || host == "usher.ttvnw.net" ||
            (host.endsWith(".ttvnw.net") && url.encodedPath.endsWith(".m3u8"))
        if (!fresh || !response.isSuccessful || response.header("Age") != null) return
        val sent = response.sentRequestAtMillis
        val received = response.receivedResponseAtMillis
        if (host == "usher.ttvnw.net") {
            val master = response.peekBody(MAX_PEEK).string()
            ServerClock.twitchServerTimeMs(master)?.let { clock.onSample(it, 10, sent, received) }
        }
        response.headers.getDate("Date")?.time?.let { clock.onSample(it, 1_000, sent, received) }
    }

    private companion object {
        const val MAX_PEEK = 64L * 1024
    }
}
