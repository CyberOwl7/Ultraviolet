package app.ultraviolet.twitch.check

import app.ultraviolet.twitch.gql.IntegrityToken
import app.ultraviolet.twitch.gql.SignedAnswer
import app.ultraviolet.twitch.gql.signedGql
import app.ultraviolet.twitch.gqlQuery
import app.ultraviolet.twitch.obj
import app.ultraviolet.twitch.objects
import app.ultraviolet.twitch.playback.IntegrityGrab
import app.ultraviolet.twitch.randomHexId
import app.ultraviolet.twitch.str
import kotlinx.serialization.json.put
import okhttp3.OkHttpClient

/**
 * Whether Twitch lets this app past its integrity check, which it wants for follows, claims and redeems, found out
 * without any of those: it asks for the second page of the live streams, a read that Twitch guards the same way.
 *
 * Tried signed out on Dec 24 2026: the website's client gets `IntegrityCheckFailed` for that page, the Android TV app's
 * client gets the page.
 */
class IntegrityProbe(private val http: OkHttpClient, private val gqlUrl: String = "https://gql.twitch.tv/gql") {
    sealed interface Result {
        data object Passed : Result
        data object Refused : Result
        data object LoginRejected : Result
        data class Failed(val reason: String) : Result
    }

    /** As [clientId] with its login's [token]; with an integrity token [copied] or from [grab] when there is one. */
    suspend fun ask(clientId: String, token: String, copied: IntegrityToken? = null, grab: IntegrityGrab? = null): Result {
        val deviceId = randomHexId()
        suspend fun page(after: String?, copied: IntegrityToken?, grab: IntegrityGrab?) =
            http.signedGql(gqlUrl, clientId, gqlQuery(QUERY) { if (after != null) put("after", after) }, token, deviceId, copied, grab)
        val first = page(null, null, null)
        val cursor = (first as? SignedAnswer.Data)?.data?.obj("streams")?.objects("edges")?.lastOrNull()?.str("cursor")
            ?: return (first as? SignedAnswer.Data)?.let { Result.Failed("No streams in Twitch's answer") } ?: result(first)
        return result(page(cursor, copied, grab))
    }

    private fun result(answer: SignedAnswer): Result = when (answer) {
        is SignedAnswer.Data -> if (answer.data?.obj("streams") != null) Result.Passed else Result.Failed("No streams in Twitch's answer")
        SignedAnswer.NeedsIntegrity -> Result.Refused
        SignedAnswer.LoginRejected -> Result.LoginRejected
        is SignedAnswer.Failed -> Result.Failed(answer.reason)
    }

    private companion object {
        val QUERY = """
            query UvIntegrityProbe(${'$'}after: Cursor) {
              streams(first: 2, after: ${'$'}after) { edges { cursor node { id } } }
            }
        """.trimIndent()
    }
}
