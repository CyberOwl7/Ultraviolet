package app.ultraviolet.twitch.gql

import app.ultraviolet.twitch.TwitchJson
import app.ultraviolet.twitch.answer
import app.ultraviolet.twitch.gqlRequest
import app.ultraviolet.twitch.obj
import app.ultraviolet.twitch.objects
import app.ultraviolet.twitch.parsing
import app.ultraviolet.twitch.playback.IntegrityGrab
import app.ultraviolet.twitch.str
import app.ultraviolet.twitch.text.CoreText
import kotlinx.serialization.json.JsonObject
import okhttp3.OkHttpClient
import java.io.IOException

/** What Twitch's website API answered to a request sent with the twitch.tv web login. */
internal sealed interface SignedAnswer {
    /** The answer's `data`; null when it has none and names no error either. */
    data class Data(val data: JsonObject?) : SignedAnswer
    data object LoginRejected : SignedAnswer
    data object NeedsIntegrity : SignedAnswer
    /** A network problem, or the error Twitch named first. */
    data class Failed(val reason: String) : SignedAnswer

    companion object {
        /** Any error in the answer counts as one, also next to some data. */
        fun of(status: Int, text: String): SignedAnswer {
            if (status == 401 || status == 403) return LoginRejected
            val root = runCatching { TwitchJson.parseToJsonElement(text) as? JsonObject }.getOrNull() ?: return Failed(CoreText.TWITCH_ANSWERED(status))
            val errors = root.objects("errors").map { e -> e.obj("extensions")?.str("code").orEmpty() + " " + e.str("message").orEmpty() }
            fun mentions(vararg words: String) = errors.any { e -> words.any { e.contains(it, ignoreCase = true) } }
            return when {
                mentions("integrity") -> NeedsIntegrity
                mentions("unauthorized", "unauthenticated", "forbidden") -> LoginRejected
                errors.isNotEmpty() -> Failed(errors.first().trim().ifEmpty { "Twitch refused it" })
                status !in 200..299 -> Failed(CoreText.TWITCH_ANSWERED(status))
                else -> Data(root.obj("data"))
            }
        }
    }
}

/**
 * Sends [body] with the web login [token] and this app run's [deviceId], and with an integrity token when there is one
 * or Twitch asks for it ([withIntegrity]). Doesn't throw: a network problem is [SignedAnswer.Failed].
 */
internal suspend fun OkHttpClient.signedGql(
    url: String,
    clientId: String,
    body: JsonObject,
    token: String,
    deviceId: String,
    copied: IntegrityToken?,
    grab: IntegrityGrab?,
): SignedAnswer = withIntegrity<SignedAnswer>(copied, grab, refused = { it == SignedAnswer.NeedsIntegrity }) { integrityToken ->
    val headers = mapOf("X-Device-Id" to deviceId) + integrityToken?.headers().orEmpty()
    try {
        val (code, text) = answer(gqlRequest(url, integrityToken?.clientId ?: clientId, body, auth = token, headers = headers))
        parsing { SignedAnswer.of(code, text) }
    } catch (e: IOException) {
        SignedAnswer.Failed(e.message ?: "Network error")
    }
}
