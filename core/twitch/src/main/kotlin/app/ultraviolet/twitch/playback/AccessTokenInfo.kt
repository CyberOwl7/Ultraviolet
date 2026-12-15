package app.ultraviolet.twitch.playback

import app.ultraviolet.twitch.TwitchJson
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** Why a stream comes without ads for this viewer. */
enum class AdFreeReason {
    /** The twitch.tv login has Turbo. */
    Turbo,
    /** The twitch.tv login is subscribed to the channel. */
    Subscriber,
    /** Twitch says no ads for this viewer without saying why (e.g. the channel's own account, staff). */
    NoAds,
}

/**
 * What Twitch's playback access token says about this viewer. The token's `value` is a JSON string; checked against
 * a real anonymous token (2026-11-25) it has, among others: `"show_ads":true`, `"hide_ads":false`,
 * `"server_ads":true`, `"subscriber":false`, `"turbo":false`, `"user_id":null`, `"role":""`, `"expires":<epoch s>`.
 * Only those fields are read, all optional: Twitch can change the token at any time, and a field that's missing or
 * of another type just counts as unknown.
 */
data class AccessTokenInfo(
    /** When the token (and so the usher URL built from it) stops working, in epoch seconds; null when unknown. */
    val expiresAtEpochSec: Long? = null,
    val subscriber: Boolean? = null,
    val turbo: Boolean? = null,
    val showAds: Boolean? = null,
    val hideAds: Boolean? = null,
    val userId: String? = null,
) {
    /**
     * Ad-free for this viewer, and why; null if ads are to be expected (or nothing says otherwise). A subscription
     * or Turbo counts by itself (both include ad-free viewing on Twitch); otherwise only an explicit
     * `hide_ads: true` or `show_ads: false` does.
     */
    val adFree: AdFreeReason?
        get() = when {
            turbo == true -> AdFreeReason.Turbo
            subscriber == true -> AdFreeReason.Subscriber
            hideAds == true || showAds == false -> AdFreeReason.NoAds
            else -> null
        }

    /** Whether the token has run out at [nowEpochMs] (or will within [marginMs]); false when its expiry is unknown. */
    fun isExpired(nowEpochMs: Long, marginMs: Long = 0): Boolean =
        expiresAtEpochSec != null && nowEpochMs + marginMs >= expiresAtEpochSec * 1_000

    companion object {
        /** Reads the token's `value` (a JSON string). Never throws: anything unreadable gives an empty info. */
        fun parse(value: String?): AccessTokenInfo {
            if (value.isNullOrBlank()) return AccessTokenInfo()
            val json = runCatching { TwitchJson.parseToJsonElement(value).jsonObject }.getOrNull() ?: return AccessTokenInfo()
            return AccessTokenInfo(
                expiresAtEpochSec = json.long("expires"),
                subscriber = json.bool("subscriber"),
                turbo = json.bool("turbo"),
                showAds = json.bool("show_ads"),
                hideAds = json.bool("hide_ads"),
                userId = (json["user_id"] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() && it != "null" },
            )
        }

        /** The token inside an usher master playlist URL (its `token` query parameter), parsed. */
        fun fromUsherUrl(url: String): AccessTokenInfo = parse(url.toHttpUrlOrNull()?.queryParameter("token"))

        private fun JsonObject.bool(key: String): Boolean? = (this[key] as? JsonPrimitive)?.let {
            it.booleanOrNull ?: it.contentOrNull?.toBooleanStrictOrNull()
        }

        private fun JsonObject.long(key: String): Long? = (this[key] as? JsonPrimitive)?.let {
            it.longOrNull ?: it.contentOrNull?.toDoubleOrNull()?.toLong()
        }
    }
}
