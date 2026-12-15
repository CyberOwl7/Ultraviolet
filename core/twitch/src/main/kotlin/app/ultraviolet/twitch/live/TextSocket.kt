package app.ultraviolet.twitch.live

import kotlinx.coroutines.channels.Channel
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener

/**
 * A WebSocket as a channel of incoming text frames, for the live-event clients ([HermesClient], 7TV's
 * [app.ultraviolet.twitch.emotes.SevenTvEventApi], EventSub, OBS). [incoming] closes when the socket does; [end]
 * says how (the last of these to happen), [closeReason] in words. Ping frames are answered by OkHttp itself.
 */
internal class TextSocket private constructor(val incoming: Channel<String>) {
    sealed interface End {
        /** The far end closed it with [code] and [text]. */
        data class Closed(val code: Int, val text: String) : End
        /** The connection broke; [status] is the HTTP answer to the upgrade, if any. */
        data class Failed(val error: Throwable, val status: Int?) : End
        /** We closed it for this reason ([close]). */
        data class Local(val text: String) : End
    }

    @Volatile var end: End? = null
        private set
    /** The far end's close code; kept even if the connection then breaks (OBS tells a wrong password this way). */
    @Volatile var closeCode: Int? = null
        private set
    private lateinit var ws: WebSocket

    val closeReason: String?
        get() = when (val e = end) {
            is End.Closed -> "Closed (${e.code}${if (e.text.isNotEmpty()) ", ${e.text}" else ""})"
            is End.Failed -> e.error.javaClass.simpleName + (e.status?.let { " (HTTP $it)" } ?: "")
            is End.Local -> e.text
            null -> null
        }

    /** False when the socket is already gone (the frame is dropped). */
    fun send(text: String): Boolean = ws.send(text)

    fun close() {
        ws.cancel()
        incoming.close()
    }

    fun close(reason: String) {
        end = End.Local(reason)
        close()
    }

    companion object {
        fun open(http: OkHttpClient, url: String, headers: Map<String, String> = emptyMap()): TextSocket {
            val socket = TextSocket(Channel(Channel.UNLIMITED))
            val request = Request.Builder().url(url).apply { headers.forEach { (k, v) -> header(k, v) } }.build()
            socket.ws = http.newWebSocket(request, object : WebSocketListener() {
                override fun onMessage(webSocket: WebSocket, text: String) {
                    socket.incoming.trySend(text)
                }

                override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                    socket.closeCode = code
                    socket.end = End.Closed(code, reason)
                    webSocket.close(1000, null)
                    socket.incoming.close()
                }

                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                    socket.end = End.Failed(t, response?.code)
                    socket.incoming.close()
                }
            })
            return socket
        }
    }
}

/** Reconnect waits shared by the live-event sockets: quick at first, then every 30 s at most. */
internal val LIVE_BACKOFF_SECONDS = intArrayOf(1, 2, 5, 10, 20, 30)
