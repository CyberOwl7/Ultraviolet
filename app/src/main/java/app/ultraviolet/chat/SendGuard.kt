package app.ultraviolet.chat

import android.os.SystemClock
import app.ultraviolet.R
import app.ultraviolet.twitch.TwitchApiException
import app.ultraviolet.ui.mod.ModQuestion
import app.ultraviolet.ui.mod.ModText
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.UnknownHostException
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Asks before the same message goes out twice in a row to the same chat (or whisper) within [WINDOW_MS]: a tap or key too
 * many, a keyboard that puts the text back, or a second try after a connection that broke off when the first one may have
 * arrived. One for the whole app, so a chat opened anew (rotated, minimized, in multi-view) still knows.
 */
@Singleton
class SendGuard @Inject constructor() {
    internal var clock: () -> Long = SystemClock::elapsedRealtime

    /** [sure]: Twitch took it; else it is on its way, or nobody knows. */
    private class Last(val text: String, val replyTo: String?, val sure: Boolean, val at: Long)

    /** One message being sent. */
    class Attempt internal constructor() {
        internal var unclear = false

        /** Sending ended in [e]: whether the message went out all the same may be unknown. */
        fun failed(e: Throwable) {
            unclear = mayHaveArrived(e)
        }
    }

    private val last = ConcurrentHashMap<String, Last>()

    /**
     * Has [send] send [text] to [chat] (a key of its own for each chat or person); true when it did. When it repeats the
     * message before it, [ask] comes first, and without a yes nothing is sent (false).
     */
    suspend fun send(
        chat: String,
        text: String,
        replyTo: String?,
        ask: suspend (ModQuestion) -> Boolean,
        send: suspend (Attempt) -> Boolean,
    ): Boolean {
        repeated(chat, text, replyTo)?.let { if (!ask(question(it))) return false }
        val before = last[chat]
        val mine = Last(text, replyTo, sure = false, clock())
        last[chat] = mine
        val attempt = Attempt()
        // Stays unclear when the screen goes away (or something throws) halfway.
        var after: Last? = null
        var done = false
        try {
            val sent = send(attempt)
            done = !attempt.unclear
            if (done) after = if (sent) Last(text, replyTo, sure = true, clock()) else before
            return sent
        } finally {
            if (!done) after = Last(text, replyTo, sure = false, clock())
            // Unless another message went to this chat meanwhile.
            val now = after
            if (now != null) last.replace(chat, mine, now) else last.remove(chat, mine)
        }
    }

    fun clear() = last.clear()

    private fun repeated(chat: String, text: String, replyTo: String?): Last? = last[chat]?.takeIf {
        it.text == text && clock() - it.at < WINDOW_MS &&
            // The same answer to somebody else is meant. (A reply is over once sent, so its double comes without one.)
            (replyTo == null || replyTo == it.replyTo)
    }

    private fun question(last: Last) = ModQuestion(
        ModText.Res(R.string.send_again_title),
        ModText.Res(if (last.sure) R.string.send_again_text else R.string.send_again_unclear, listOf(last.text)),
        R.string.send_again,
    )

    companion object {
        /** As long as Twitch itself minds a message that is identical to the one before. */
        const val WINDOW_MS = 30_000L

        /** False when the message surely didn't get to Twitch, or Twitch turned it down. */
        internal fun mayHaveArrived(e: Throwable): Boolean = when (e) {
            is TwitchApiException -> e.status >= 500
            is UnknownHostException, is ConnectException, is NoRouteToHostException -> false
            else -> true // broken off on the way, or an answer that couldn't be read
        }
    }
}
