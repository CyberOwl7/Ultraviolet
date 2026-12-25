package app.ultraviolet.twitch.gql

import app.ultraviolet.twitch.gqlQuery
import app.ultraviolet.twitch.obj
import app.ultraviolet.twitch.playback.IntegrityGrab
import app.ultraviolet.twitch.playback.PlaybackResolver
import app.ultraviolet.twitch.randomHexId
import app.ultraviolet.twitch.str
import app.ultraviolet.twitch.text.CoreText
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import okhttp3.OkHttpClient

/** How a follow or unfollow through Twitch's website API went. */
sealed interface FollowResult {
    data object Success : FollowResult

    /** No twitch.tv web login (the `auth-token` cookie) to send. */
    data object NoWebLogin : FollowResult

    /** Twitch refused the web login (expired, logged out on twitch.tv). */
    data object WebLoginRejected : FollowResult

    /**
     * Twitch asked for a `Client-Integrity` token, which only its own website and apps can produce (it is computed by
     * an anti-bot script in the browser). Checked on 2026-11-25: both mutations answer `IntegrityCheckFailed` without
     * one, so this is the expected outcome for now.
     */
    data object NeedsIntegrity : FollowResult

    /** Anything else: a network problem, or an error code from Twitch (e.g. a follow limit). */
    data class Failed(val reason: String) : FollowResult
}

/**
 * Following and unfollowing channels. The official API (Helix) has had no follow/unfollow endpoint since 2023, so
 * the only way is the `followUser` / `unfollowUser` mutations of Twitch's website GraphQL API, sent with the user's
 * twitch.tv web login (WebLoginStore) and the website's public client ID, as twitch.tv itself does. Isolated here
 * because it is unofficial: Twitch can change or block it at any time, and currently requires an integrity token
 * (see [FollowResult.NeedsIntegrity]). Never throws; every outcome is a [FollowResult].
 *
 * Schema checked against gql.twitch.tv on 2026-11-25 (`followUser(input: FollowUserInput!)` with `targetID` and
 * `disableNotifications`, returning `follow { followedAt }` and `error { code }`; `unfollowUser(input:
 * UnfollowUserInput!)` with `targetID`).
 */
class GqlFollows(
    private val http: OkHttpClient,
    private val webToken: () -> String?,
    private val gqlUrl: String = "https://gql.twitch.tv/gql",
    private val clientId: String = PlaybackResolver.WEB_PLAYER_CLIENT_ID,
    private val deviceId: String = randomHexId(),
    /** Opt-in test: a `Client-Integrity` token copied from Twitch's page, sent along when there is one. */
    private val integrity: () -> IntegrityToken? = { null },
    /** Automatic integrity tokens from Twitch's page ([withIntegrity]); none when null. */
    private val integrityGrab: IntegrityGrab? = null,
) {
    /** Follows [channelId]; [notifications] is Twitch's own "notify me when live" (its emails / app pushes). */
    suspend fun follow(channelId: String, notifications: Boolean = false): FollowResult =
        mutate("followUser", FOLLOW, channelId) { put("disableNotifications", !notifications) }

    suspend fun unfollow(channelId: String): FollowResult = mutate("unfollowUser", UNFOLLOW, channelId) {}

    private suspend fun mutate(
        field: String,
        query: String,
        channelId: String,
        extra: JsonObjectBuilder.() -> Unit,
    ): FollowResult {
        val token = webToken()?.takeIf { it.isNotBlank() } ?: return FollowResult.NoWebLogin
        val body = gqlQuery(query) {
            putJsonObject("input") {
                put("targetID", channelId)
                extra()
            }
        }
        return when (val answer = http.signedGql(gqlUrl, clientId, body, token, deviceId, integrity(), integrityGrab)) {
            SignedAnswer.LoginRejected -> FollowResult.WebLoginRejected
            SignedAnswer.NeedsIntegrity -> FollowResult.NeedsIntegrity
            is SignedAnswer.Failed -> FollowResult.Failed(answer.reason)
            is SignedAnswer.Data -> {
                val result = answer.data?.obj(field) ?: return FollowResult.Failed(CoreText.REFUSED())
                result.obj("error")?.str("code")?.let { FollowResult.Failed(it) } ?: FollowResult.Success
            }
        }
    }

    internal companion object {
        val FOLLOW = """
            mutation FollowUser(${'$'}input: FollowUserInput!) {
              followUser(input: ${'$'}input) { follow { followedAt } error { code } }
            }
        """.trimIndent()

        val UNFOLLOW = """
            mutation UnfollowUser(${'$'}input: UnfollowUserInput!) {
              unfollowUser(input: ${'$'}input) { follow { followedAt } }
            }
        """.trimIndent()
    }
}
