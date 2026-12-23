package app.ultraviolet.twitch.auth

import app.ultraviolet.twitch.TwitchApiException
import app.ultraviolet.twitch.TwitchJson
import app.ultraviolet.twitch.answer
import app.ultraviolet.twitch.await
import kotlinx.coroutines.delay
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException

/** Tokens for one logged-in user. [expiresAtEpochSeconds] is when [accessToken] stops working. */
@Serializable
data class TokenSet(
    val accessToken: String,
    val refreshToken: String?,
    val expiresAtEpochSeconds: Long,
    val scopes: List<String>,
) {
    /** Without the tokens, in case one ends up in a log or an error message. */
    override fun toString() = "TokenSet(refreshable ${refreshToken != null}, expires $expiresAtEpochSeconds, scopes $scopes)"
}

/** What the user must do to log in: open [verificationUri] (it already contains [userCode]) and approve. */
data class DeviceCode(
    val deviceCode: String,
    val userCode: String,
    val verificationUri: String,
    val expiresInSeconds: Int,
    val intervalSeconds: Int,
) {
    /** Without the codes: whoever has the device code gets the login once it's approved. */
    override fun toString() = "DeviceCode(expires in $expiresInSeconds s)"
}

/** Who a token belongs to, from Twitch's validate endpoint. */
data class TokenOwner(val userId: String, val login: String, val scopes: List<String>, val expiresInSeconds: Long)

sealed interface DeviceCodeResult {
    data class Success(val tokens: TokenSet) : DeviceCodeResult
    data object Expired : DeviceCodeResult
    data object Denied : DeviceCodeResult
}

/**
 * OAuth Device Code Flow for a public client (no client secret in the app). See
 * https://dev.twitch.tv/docs/authentication/getting-tokens-oauth/#device-code-grant-flow
 *
 * The Twitch application must be registered with client type "Public". Refresh tokens of public clients are
 * single-use and expire after 30 days unused; after that the user logs in again.
 */
class DeviceCodeAuth(
    private val http: OkHttpClient,
    private val clientId: String,
    private val baseUrl: String = "https://id.twitch.tv",
    private val now: () -> Long = { System.currentTimeMillis() / 1000 },
) {
    suspend fun start(scopes: List<String> = Scopes.requested): DeviceCode {
        val body = FormBody.Builder()
            .add("client_id", clientId)
            .add("scopes", scopes.joinToString(" "))
            .build()
        val json = post("/oauth2/device", body)
        val r = TwitchJson.decodeFromString<DeviceResponse>(json)
        return DeviceCode(r.deviceCode, r.userCode, r.verificationUri, r.expiresIn, r.interval.coerceAtLeast(1))
    }

    /**
     * Polls until the user approved, denied, or the code expired. Cancel the coroutine to stop early.
     *
     * A failed connection doesn't end the wait: the user is approving in a browser meanwhile, and phones often cut a
     * background app's network (Samsung's battery saving does). The next poll tries again until the code expires.
     * The same goes for a server error from Twitch (5xx) and for "too many requests" (429).
     */
    suspend fun awaitApproval(code: DeviceCode, scopes: List<String> = Scopes.requested): DeviceCodeResult {
        var interval = code.intervalSeconds.toLong()
        val deadline = now() + code.expiresInSeconds
        while (now() < deadline) {
            delay(interval * 1000)
            val body = FormBody.Builder()
                .add("client_id", clientId)
                .add("scopes", scopes.joinToString(" "))
                .add("device_code", code.deviceCode)
                .add("grant_type", "urn:ietf:params:oauth:grant-type:device_code")
                .build()
            val (status, text) = try {
                http.answer(Request.Builder().url("$baseUrl/oauth2/token").post(body).build())
            } catch (_: IOException) {
                continue
            }
            if (status in 200..299) return DeviceCodeResult.Success(parseTokens(text))
            // Twitch having trouble (5xx) is no answer about the code either: ask again at the next poll, and
            // more slowly when it says the polls come too fast (429).
            if (status >= 500) continue
            if (status == 429) {
                interval += 5
                continue
            }
            when (errorMessage(text)) {
                "authorization_pending" -> Unit
                "slow_down" -> interval += 5
                "expired_token", "invalid device code" -> return DeviceCodeResult.Expired
                "access_denied" -> return DeviceCodeResult.Denied
                else -> throw refusal(status, text)
            }
        }
        return DeviceCodeResult.Expired
    }

    /** Exchanges a refresh token for new tokens. Throws [TwitchApiException] (400/401) when it is no longer valid. */
    suspend fun refresh(refreshToken: String): TokenSet {
        val body = FormBody.Builder()
            .add("client_id", clientId)
            .add("grant_type", "refresh_token")
            .add("refresh_token", refreshToken)
            .build()
        return parseTokens(post("/oauth2/token", body))
    }

    /** The owner of [accessToken], or null if Twitch no longer accepts it. */
    suspend fun validate(accessToken: String): TokenOwner? {
        val request = Request.Builder().url("$baseUrl/oauth2/validate")
            .header("Authorization", "OAuth $accessToken").build()
        val (status, text) = http.answer(request)
        if (status == 401) return null
        if (status !in 200..299) throw refusal(status, text)
        val r = TwitchJson.decodeFromString<ValidateResponse>(text)
        return TokenOwner(r.userId, r.login, r.scopes, r.expiresIn)
    }

    /** Invalidates [accessToken] at Twitch (logout). Failures are ignored: the token is dropped locally anyway. */
    suspend fun revoke(accessToken: String) {
        runCatching {
            val body = FormBody.Builder().add("client_id", clientId).add("token", accessToken).build()
            http.newCall(Request.Builder().url("$baseUrl/oauth2/revoke").post(body).build()).await().close()
        }
    }

    private suspend fun post(path: String, body: FormBody): String {
        val (status, text) = http.answer(Request.Builder().url(baseUrl + path).post(body).build())
        if (status !in 200..299) throw refusal(status, text)
        return text
    }

    private fun parseTokens(json: String): TokenSet {
        val r = TwitchJson.decodeFromString<TokenResponse>(json)
        return TokenSet(r.accessToken, r.refreshToken, now() + r.expiresIn, r.scope)
    }

    private fun refusal(status: Int, text: String) = TwitchApiException(status, errorMessage(text) ?: text)

    private fun errorMessage(json: String): String? =
        runCatching { TwitchJson.decodeFromString<ErrorResponse>(json).message }.getOrNull()

    @Serializable
    private data class DeviceResponse(
        @SerialName("device_code") val deviceCode: String,
        @SerialName("user_code") val userCode: String,
        @SerialName("verification_uri") val verificationUri: String,
        @SerialName("expires_in") val expiresIn: Int,
        val interval: Int = 5,
    )

    @Serializable
    private data class TokenResponse(
        @SerialName("access_token") val accessToken: String,
        @SerialName("refresh_token") val refreshToken: String? = null,
        @SerialName("expires_in") val expiresIn: Long = 0,
        val scope: List<String> = emptyList(),
    )

    @Serializable
    private data class ValidateResponse(
        @SerialName("user_id") val userId: String,
        val login: String,
        val scopes: List<String> = emptyList(),
        @SerialName("expires_in") val expiresIn: Long = 0,
    )

    @Serializable
    private data class ErrorResponse(val message: String? = null)
}
