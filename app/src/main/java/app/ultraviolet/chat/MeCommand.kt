package app.ultraviolet.chat

import app.ultraviolet.debug.DebugLog
import app.ultraviolet.session.SessionStore
import app.ultraviolet.session.WebLoginStore
import app.ultraviolet.twitch.auth.Scopes
import app.ultraviolet.twitch.chat.IrcActionSender
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import javax.inject.Singleton

/**
 * Twitch's /me: the message is sent as an action over chat IRC (the API can't send one), as anyone (viewer or mod).
 * Signed in with the app's login when it has the chat scopes (logins from before /me lack them), else with the
 * twitch.tv sign-in when it is the same account.
 */
@Singleton
class MeCommand @Inject constructor(
    private val session: SessionStore,
    private val webLogin: WebLoginStore,
    private val irc: IrcActionSender,
) {
    /** Null when sent, else why not (for a line in chat). */
    suspend fun send(channelLogin: String, text: String, replyParentId: String?): String? {
        val me = session.account ?: return "Not signed in"
        val tokens = buildList {
            if (session.hasScopes(Scopes.ircChat)) session.accessToken()?.let { add(it) }
            webLogin.awaitLoaded()
            webLogin.token?.takeIf { webLogin.login.value.equals(me.login, ignoreCase = true) }?.let { add(it) }
        }
        for (token in tokens) {
            val result = try {
                irc.send(token, me.login, channelLogin, text, replyParentId)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                IrcActionSender.Result.Failed(e.message ?: e.javaClass.simpleName)
            }
            // The outcome's kind only: its text is Twitch's notice or an error's message, and the channel is a name.
            // Spelled out: a class name reads as a letter in a release build (names are shortened there).
            val outcome = when (result) {
                IrcActionSender.Result.Sent -> "sent"
                IrcActionSender.Result.LoginRefused -> "login refused"
                is IrcActionSender.Result.Refused -> "refused by Twitch"
                is IrcActionSender.Result.Failed -> "failed"
            }
            DebugLog.log("chat", "/me: $outcome")
            when (result) {
                IrcActionSender.Result.Sent -> return null
                IrcActionSender.Result.LoginRefused -> continue
                is IrcActionSender.Result.Refused -> return result.text.ifBlank { "Twitch refused it" }
                is IrcActionSender.Result.Failed -> return result.reason
            }
        }
        return NEEDS_LOGIN
    }

    companion object {
        const val NEEDS_LOGIN = "/me needs a chat permission your login doesn't have yet: log out and in again, " +
            "or log in to twitch.tv in Settings with this account"

        /** The words after "/me" when [text] is a /me command ("" when there are none), else null. */
        fun body(text: String): String? {
            val t = text.trim()
            if (!t.startsWith("/me", ignoreCase = true)) return null
            val rest = t.substring(3)
            return if (rest.isEmpty() || rest[0].isWhitespace()) rest.trim() else null
        }
    }
}
