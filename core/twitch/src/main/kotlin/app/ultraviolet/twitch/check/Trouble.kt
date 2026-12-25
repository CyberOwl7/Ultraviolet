package app.ultraviolet.twitch.check

import app.ultraviolet.twitch.TwitchApiException
import app.ultraviolet.twitch.TwitchJson
import app.ultraviolet.twitch.objects
import app.ultraviolet.twitch.playback.PlaybackException
import app.ultraviolet.twitch.playback.VideoPlaybackException
import app.ultraviolet.twitch.str
import kotlinx.serialization.json.JsonObject
import okhttp3.Interceptor
import okhttp3.Response
import java.io.IOException

/** Why something didn't work: [kind], for the user, and [words], what Twitch (or the network) said, for whoever fixes it. */
data class Trouble(val kind: Kind, val words: String) {
    enum class Kind {
        /** The login has run out or was taken back. */
        LoginRejected,
        /** Twitch asks for the integrity check only its own page can pass. */
        Integrity,
        /** Twitch no longer knows the request, or answers something the app can't read: the app needs an update. */
        Changed,
        /** The login is fine but may not do this (a permission is missing, or it isn't the account's to do). */
        NotAllowed,
        TooMany,
        TwitchDown,
        /** No answer at all: no network, a blocked address. */
        Unreachable,
        Unknown,
    }

    companion object {
        private const val MAX_WORDS = 240

        fun of(e: Throwable): Trouble {
            // An answer that can't be read is quoted by the parser, names and all: only what is wrong with it.
            val words = (e.message ?: e.javaClass.simpleName).substringBefore("\nJSON input").trim()
            return when (e) {
                is NotSentException -> Trouble(Kind.Unknown, words)
                is TwitchApiException -> answered(e.status, words.removePrefix("Twitch API error ${e.status}: "))
                is PlaybackException.IntegrityRequired, is VideoPlaybackException.IntegrityRequired -> Trouble(Kind.Integrity, "Integrity check")
                is PlaybackException.Forbidden -> Trouble(Kind.NotAllowed, words)
                // Most others name the channel or video, which is nobody else's business: not in words to be shared.
                is PlaybackException, is VideoPlaybackException -> Trouble(Kind.Unknown, e.javaClass.simpleName)
                is IOException -> Trouble(Kind.Unreachable, words)
                else -> Trouble(Kind.Changed, words)
            }.let { it.copy(words = it.words.take(MAX_WORDS)) }
        }

        /** An answer with [status], and [words] from it. */
        fun answered(status: Int, words: String): Trouble {
            val kind = kindOf(words)
            return Trouble(
                when {
                    kind != Kind.Unknown -> kind
                    // Helix says 401 for a missing permission too.
                    status == 401 -> if (words.contains("scope", ignoreCase = true)) Kind.NotAllowed else Kind.LoginRejected
                    status == 403 -> Kind.NotAllowed
                    status == 429 -> Kind.TooMany
                    status >= 500 -> Kind.TwitchDown
                    status in 400..499 -> Kind.Changed
                    else -> Kind.Unknown
                },
                if (status in 200..299) words else "$status $words",
            )
        }

        private val CHANGED = listOf(
            "PersistedQueryNotFound", "Cannot query field", "Unknown argument", "Unknown type", "Unknown fragment", "got invalid value",
            "of required type", "operation with name", "must have a selection", "must not have a selection", "is not executable", "never used",
        )
        private val DOWN = listOf("service timeout", "service error", "service unavailable", "server error", "context deadline exceeded")

        private fun kindOf(words: String): Kind = when {
            words.contains("integrity", ignoreCase = true) -> Kind.Integrity
            words.contains("unauthenticated", ignoreCase = true) -> Kind.LoginRejected
            CHANGED.any { words.contains(it, ignoreCase = true) } -> Kind.Changed
            DOWN.any { words.contains(it, ignoreCase = true) } -> Kind.TwitchDown
            else -> Kind.Unknown
        }

        /** What a website API answer complains about; null when it doesn't. */
        fun inAnswer(status: Int, text: String): Trouble? {
            val root = runCatching { TwitchJson.parseToJsonElement(text) as? JsonObject }.getOrNull()
            val error = root?.objects("errors")?.firstNotNullOfOrNull { it.str("message") } ?: root?.str("message") ?: root?.str("error")
            if (status in 200..299 && error == null) return null
            return answered(status, error ?: "").let { it.copy(words = it.words.trim().take(MAX_WORDS)) }
        }
    }
}

/**
 * Listens to the answers that go through it, for the Twitch check: much of the app takes a refusal for "nothing there",
 * which is right for a chat screen but leaves out what went wrong.
 */
class TroubleListener : Interceptor {
    /** The last thing that went wrong, if anything did. */
    @Volatile var heard: Trouble? = null
        private set

    override fun intercept(chain: Interceptor.Chain): Response {
        val response = try {
            chain.proceed(chain.request())
        } catch (e: IOException) {
            heard = Trouble.of(e)
            throw e
        }
        // A 404 is how some of Twitch says "none".
        if (response.code != 404) Trouble.inAnswer(response.code, response.peekBody(PEEK).string())?.let { heard = it }
        return response
    }

    private companion object {
        /** Longer answers aren't complaints; cut off, they are no JSON and pass for fine. */
        const val PEEK = 64 * 1024L
    }
}
