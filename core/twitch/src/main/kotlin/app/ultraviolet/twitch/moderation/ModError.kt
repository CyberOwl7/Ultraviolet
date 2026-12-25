package app.ultraviolet.twitch.moderation

import app.ultraviolet.twitch.TwitchApiException
import java.io.IOException

/**
 * Why a moderation call failed, sorted into what a moderator can act on. Twitch's error texts are English
 * sentences that differ per endpoint, so they are matched loosely here (and kept in [detail] for anything else).
 */
sealed interface ModError {
    val detail: String

    /** Not a moderator here (any more), or the token lacks the scope: logging in again may help. */
    data class NoPermission(override val detail: String) : ModError
    /** The login is from before the app asked for what this needs: logging in again helps. */
    data class NeedsLogin(override val detail: String) : ModError
    /** The target can't be banned/timed out/warned/deleted: a moderator, the broadcaster, staff, or yourself. */
    data class Protected(override val detail: String) : ModError
    data class AlreadyBanned(override val detail: String) : ModError
    data class NotBanned(override val detail: String) : ModError
    /** Someone else is changing the same user right now (409); trying again works. */
    data class Busy(override val detail: String) : ModError
    data class RateLimited(override val detail: String) : ModError
    /** The message is gone or older than Twitch allows (6 hours for deletes), or the AutoMod item expired. */
    data class Gone(override val detail: String) : ModError
    /** The reason or announcement was refused by Twitch's own moderation. */
    data class TextRejected(override val detail: String) : ModError
    data class Network(override val detail: String) : ModError
    data class Other(override val detail: String) : ModError

    companion object {
        fun from(e: Throwable): ModError {
            if (e !is TwitchApiException) {
                val text = e.message ?: e.toString()
                return if (e is IOException) Network(text) else Other(text)
            }
            val text = twitchMessage(e)
            val lower = text.lowercase()
            return when {
                e.status == 429 -> RateLimited(text)
                e.status == 409 -> Busy(text)
                e.status == 401 || e.status == 403 -> NoPermission(text)
                "already banned" in lower -> AlreadyBanned(text)
                "is not banned" in lower || "not banned" in lower -> NotBanned(text)
                "may not be" in lower || "cannot be" in lower || "another moderator" in lower ||
                    "the broadcaster's messages" in lower || "may not delete" in lower -> Protected(text)
                "moderation standards" in lower || "failed review" in lower -> TextRejected(text)
                e.status == 404 || "already allowed or denied" in lower || "expired" in lower ||
                    "more than 6 hours" in lower -> Gone(text)
                else -> Other(text)
            }
        }

        /** The text Twitch sent, without the "Twitch API error 400: " prefix [TwitchApiException] adds. */
        fun twitchMessage(e: TwitchApiException): String =
            e.message?.substringAfter(": ", missingDelimiterValue = e.message ?: "")?.trim().orEmpty()
    }
}
