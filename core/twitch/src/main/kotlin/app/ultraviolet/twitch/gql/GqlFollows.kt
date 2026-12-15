package app.ultraviolet.twitch.gql

import app.ultraviolet.twitch.TwitchJson
import app.ultraviolet.twitch.await
import app.ultraviolet.twitch.gqlRequest
import app.ultraviolet.twitch.playback.IntegrityGrab
import app.ultraviolet.twitch.playback.PlaybackResolver
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import okhttp3.OkHttpClient
import java.io.IOException
import java.util.UUID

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
    private val deviceId: String = UUID.randomUUID().toString().replace("-", ""),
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
        extra: kotlinx.serialization.json.JsonObjectBuilder.() -> Unit,
    ): FollowResult {
        val token = webToken()?.takeIf { it.isNotBlank() } ?: return FollowResult.NoWebLogin
        val body = buildJsonObject {
            put("query", query)
            putJsonObject("variables") {
                putJsonObject("input") {
                    put("targetID", channelId)
                    extra()
                }
            }
        }
        return withIntegrity<FollowResult>(integrity(), integrityGrab, refused = { it == FollowResult.NeedsIntegrity }) { integrityToken ->
            val request = gqlRequest(
                gqlUrl,
                integrityToken?.clientId ?: clientId,
                body,
                auth = token,
                headers = mapOf("X-Device-Id" to deviceId) + integrityToken?.headers().orEmpty(),
            )
            try {
                val (code, text) = http.newCall(request).await().use { it.code to it.body.string() }
                parse(field, code, text)
            } catch (e: IOException) {
                FollowResult.Failed(e.message ?: "Network error")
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

        /** Reads Twitch's answer to a follow/unfollow mutation. */
        fun parse(field: String, status: Int, text: String): FollowResult {
            if (status == 401 || status == 403) return FollowResult.WebLoginRejected
            val root = runCatching { TwitchJson.parseToJsonElement(text).jsonObject }.getOrNull()
                ?: return FollowResult.Failed("Twitch answered $status")
            val errors = (root["errors"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }
            val codes = errors.map { e ->
                ((e["extensions"] as? JsonObject)?.get("code")?.jsonPrimitive?.contentOrNull ?: "") + " " +
                    (e["message"]?.jsonPrimitive?.contentOrNull ?: "")
            }
            if (codes.any { "integrity" in it.lowercase() }) return FollowResult.NeedsIntegrity
            if (codes.any { c -> listOf("unauthorized", "unauthenticated", "forbidden").any { it in c.lowercase() } }) {
                return FollowResult.WebLoginRejected
            }
            if (errors.isNotEmpty()) return FollowResult.Failed(codes.first().trim().ifEmpty { "Twitch refused it" })
            if (status !in 200..299) return FollowResult.Failed("Twitch answered $status")
            val result = (root["data"] as? JsonObject)?.get(field) as? JsonObject
                ?: return FollowResult.Failed("Twitch refused it")
            val errorCode = (result["error"] as? JsonObject)?.get("code")?.jsonPrimitive?.contentOrNull
            if (errorCode != null) return FollowResult.Failed(errorCode)
            return FollowResult.Success
        }
    }
}
