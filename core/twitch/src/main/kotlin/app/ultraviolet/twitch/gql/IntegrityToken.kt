package app.ultraviolet.twitch.gql

import app.ultraviolet.twitch.TwitchJson
import app.ultraviolet.twitch.playback.IntegrityGrab
import app.ultraviolet.twitch.playback.PlaybackResolver
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.time.OffsetDateTime
import java.util.Base64

/**
 * A `Client-Integrity` token copied from a request Twitch's own page sent to gql.twitch.tv (a signed-in page the user
 * had open, or one loaded out of sight by an [IntegrityGrab]), with what Twitch may have bound it to (the page's
 * client ID, device ID and user agent). The stream token request and the follow, claim and redeem mutations send it.
 */
data class IntegrityToken(
    val token: String,
    val clientId: String,
    val deviceId: String?,
    val userAgent: String?,
    /** When the token says it expires (epoch millis); null when it doesn't say, then it is sent until replaced. */
    val expiresAt: Long?,
) {
    /** Not expired (with half a minute to spare). */
    fun usable(now: Long = System.currentTimeMillis()): Boolean = expiresAt == null || now < expiresAt - 30_000

    /** Extra headers for a GQL request; the request's Client-ID must be [clientId]. */
    fun headers(): Map<String, String> = buildMap {
        put("Client-Integrity", token)
        deviceId?.let { put("X-Device-Id", it) }
        userAgent?.let { put("User-Agent", it) }
    }

    companion object {
        /** From the headers of a request to gql.twitch.tv (any case); null when it carries no token. */
        fun fromRequestHeaders(headers: Map<String, String>, pageUserAgent: String?): IntegrityToken? {
            val h = headers.entries.associate { it.key.lowercase() to it.value.trim() }
            val token = h["client-integrity"]?.takeIf { it.isNotEmpty() } ?: return null
            return IntegrityToken(
                token = token,
                clientId = h["client-id"]?.takeIf { it.isNotEmpty() } ?: PlaybackResolver.WEB_PLAYER_CLIENT_ID,
                deviceId = h["x-device-id"]?.takeIf { it.isNotEmpty() },
                userAgent = h["user-agent"]?.takeIf { it.isNotEmpty() } ?: pageUserAgent,
                expiresAt = expiry(token),
            )
        }

        /**
         * Twitch's tokens are PASETO `v4.public.<base64url(claims JSON + 64-byte signature)>`; the claims' `exp` is
         * RFC 3339 (or seconds). Null when the token isn't shaped like that.
         */
        fun expiry(token: String): Long? = runCatching {
            val parts = token.split('.')
            if (parts.size < 3 || parts[1] != "public") return null
            val raw = Base64.getUrlDecoder().decode(parts[2])
            if (raw.size <= 64) return null
            val claims = TwitchJson.parseToJsonElement(String(raw, 0, raw.size - 64, Charsets.UTF_8)).jsonObject
            val exp = claims["exp"]?.jsonPrimitive?.contentOrNull ?: return null
            exp.toLongOrNull()?.let { if (it < 100_000_000_000) it * 1000 else it }
                ?: OffsetDateTime.parse(exp).toInstant().toEpochMilli()
        }.getOrNull()
    }
}

/**
 * A signed-in GQL mutation with an integrity token: [copied] (the opt-in passive copy) or else [grab]'s cached one
 * goes along from the start; when Twitch still answers with an integrity refusal ([refused]) and [grab] is on, it is
 * sent once more with a freshly grabbed token (from Twitch's front page). A refused mutation did nothing, so sending
 * it again is safe.
 */
internal suspend fun <R> withIntegrity(
    copied: IntegrityToken?,
    grab: IntegrityGrab?,
    refused: (R) -> Boolean,
    send: suspend (IntegrityToken?) -> R,
): R {
    val auto = grab?.takeIf { it.enabled }
    val first = send(copied ?: auto?.cached(signedIn = true))
    if (auto == null || !refused(first)) return first
    val fresh = auto.grab(channel = null, signedIn = true) ?: return first
    return send(fresh)
}
