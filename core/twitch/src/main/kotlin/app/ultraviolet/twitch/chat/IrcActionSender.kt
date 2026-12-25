package app.ultraviolet.twitch.chat

import app.ultraviolet.twitch.live.TextSocket
import app.ultraviolet.twitch.text.CoreText
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient

/**
 * Sends a /me (action) message over Twitch's chat WebSocket (IRC): the Send Chat Message API has no /me (Twitch's
 * IRC migration guide: "/me | N/A | Will continue to function as expected via IRC"). One short connection per
 * message: sign in, join, send, wait briefly for Twitch's answer, leave. The token needs chat:read and chat:edit.
 */
class IrcActionSender(
    private val http: OkHttpClient,
    private val url: String = "wss://irc-ws.chat.twitch.tv:443",
) {
    sealed interface Result {
        data object Sent : Result
        /** Twitch didn't accept the token for chat (it lacks the chat scopes, or expired). */
        data object LoginRefused : Result
        /** Twitch refused the message (a NOTICE: slow mode, followers-only, banned, ...); its text. */
        data class Refused(val text: String) : Result
        data class Failed(val reason: String) : Result
    }

    /**
     * Sends [text] as a /me in [channelLogin]'s chat as [login] (the owner of [token]), replying to [replyParentId].
     * Names and the ID go into the commands as they are, on a signed-in connection: one that isn't what it should be
     * ([IrcNames]) is refused before anything is sent.
     */
    suspend fun send(token: String, login: String, channelLogin: String, text: String, replyParentId: String? = null): Result =
        withContext(Dispatchers.IO) {
            if (!IrcNames.isChannel(channelLogin) || !IrcNames.isChannel(login)) return@withContext Result.Failed(CoreText.NOT_A_CHANNEL_NAME())
            if (replyParentId != null && !IrcNames.isMessageId(replyParentId)) return@withContext Result.Failed(CoreText.CANT_REPLY())
            val channel = "#" + channelLogin.lowercase()
            val body = text.replace('\r', ' ').replace('\n', ' ').trim()
            val socket = TextSocket.open(http, url)
            val lines = Lines(socket)
            try {
                socket.send("CAP REQ :twitch.tv/tags twitch.tv/commands")
                socket.send("PASS oauth:$token")
                socket.send("NICK ${login.lowercase()}")
                val welcome = withTimeoutOrNull(CONNECT_TIMEOUT_MS) { lines.next { it.command == "001" || it.isLoginFailure() } }
                    ?: return@withContext Result.Failed(socket.closeReason ?: CoreText.CHAT_SILENT())
                if (welcome.isLoginFailure()) return@withContext Result.LoginRefused
                socket.send("JOIN $channel")
                withTimeoutOrNull(CONNECT_TIMEOUT_MS) { lines.next { it.command == "ROOMSTATE" && it.target == channel } }
                    ?: return@withContext Result.Failed(CoreText.CANT_JOIN_CHAT())
                val tags = replyParentId?.let { "@reply-parent-msg-id=$it " }.orEmpty()
                socket.send("${tags}PRIVMSG $channel :\u0001ACTION $body\u0001")
                // Twitch answers a sent message with USERSTATE and a refused one with a NOTICE; silence counts as sent.
                val answer = withTimeoutOrNull(ANSWER_TIMEOUT_MS) {
                    lines.next { (it.command == "USERSTATE" || it.command == "NOTICE") && it.target == channel }
                }
                if (answer?.command == "NOTICE") Result.Refused(answer.trailing) else Result.Sent
            } finally {
                socket.close()
            }
        }

    /** One IRC line: its command, first parameter and trailing text (tags and prefix dropped). */
    private data class Line(val command: String, val target: String?, val trailing: String) {
        fun isLoginFailure() = command == "NOTICE" && target == "*"
    }

    /** The lines of the socket's frames (a frame may hold several), answering PINGs on the way. */
    private class Lines(private val socket: TextSocket) {
        private val pending = ArrayDeque<String>()

        /** The next line matching [match], or null when the connection ends first. */
        suspend fun next(match: (Line) -> Boolean): Line? {
            while (true) {
                if (pending.isEmpty()) {
                    val frame = socket.incoming.receiveCatching().getOrNull() ?: return null
                    pending.addAll(frame.split("\r\n").filter { it.isNotBlank() })
                    continue
                }
                val raw = pending.removeFirst()
                if (raw.startsWith("PING")) {
                    socket.send("PONG" + raw.removePrefix("PING"))
                    continue
                }
                val line = parse(raw) ?: continue
                if (match(line)) return line
            }
        }

        private fun parse(raw: String): Line? {
            var rest = raw
            if (rest.startsWith("@")) rest = rest.substringAfter(' ', "")
            if (rest.startsWith(":")) rest = rest.substringAfter(' ', "")
            val trailing = if (" :" in rest) rest.substringAfter(" :") else ""
            val head = rest.substringBefore(" :").split(' ').filter { it.isNotEmpty() }
            val command = head.firstOrNull() ?: return null
            return Line(command, head.getOrNull(1), trailing)
        }
    }

    private companion object {
        const val CONNECT_TIMEOUT_MS = 10_000L
        const val ANSWER_TIMEOUT_MS = 2_500L
    }
}
