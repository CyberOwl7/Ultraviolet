package app.ultraviolet.twitch.gql

import app.ultraviolet.twitch.TwitchApiException
import app.ultraviolet.twitch.TwitchJson
import app.ultraviolet.twitch.playback.AccessTokenInfo
import app.ultraviolet.twitch.playback.AdFreeReason
import app.ultraviolet.twitch.playback.PlaybackResolver
import app.ultraviolet.twitch.postGql
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import okhttp3.OkHttpClient

/**
 * What the twitch.tv login gets on one channel, as Twitch's website reads it for its Subscribe button and Turbo
 * badge: [subscribed] null = Twitch didn't say (field missing or refused), [turbo] the same.
 */
data class ViewerBenefits(
    val subscribed: Boolean?,
    /** "1000" / "2000" / "3000" when subscribed (Twitch's own spelling), else null. */
    val tier: String? = null,
    val prime: Boolean? = null,
    val gift: Boolean? = null,
    val turbo: Boolean?,
    /** [subscribed] / [tier] come from Twitch's official API (Helix `GET /subscriptions/user`), not the website's. */
    val official: Boolean = false,
) {
    /** Nothing known at all. */
    val unknown: Boolean get() = subscribed == null && turbo == null
}

/**
 * Reads, with the twitch.tv web login, whether the viewer is subscribed to a channel and has Turbo — the two things
 * that make Twitch's streams ad-free for them. Twitch's website asks the same of its GraphQL API: the channel's
 * `self.subscriptionBenefit` (for the Subscribe button) and `currentUser.hasTurbo`.
 *
 * Unofficial and isolated, like the rest of `gql/`. Schema checked against gql.twitch.tv on 2026-11-26 without a
 * login: an unknown field gives "Cannot query field … on type SubscriptionBenefit/User", the fields used here are
 * accepted, `user.self` is `null` and `currentUser` is `null` when anonymous, and `hasTurbo` on another user is
 * refused as "unauthenticated". **The answer with a real web token has not been seen** (no account here): when it
 * isn't what's expected, [benefits] says "unknown" and the app behaves as without it.
 *
 * A read only: nothing is changed on the account, and no integrity token is involved.
 */
class ViewerBenefitsGql(
    private val http: OkHttpClient,
    private val webToken: () -> String?,
    private val gqlUrl: String = "https://gql.twitch.tv/gql",
    private val clientId: String = PlaybackResolver.WEB_PLAYER_CLIENT_ID,
) {
    val hasLogin: Boolean get() = !webToken().isNullOrBlank()

    /**
     * The viewer's benefits on [channelLogin]; null without a web login. Throws ([TwitchApiException] or an
     * IOException) when Twitch can't be asked or refuses: callers treat that as unknown.
     */
    suspend fun benefits(channelLogin: String): ViewerBenefits? {
        val token = webToken()?.takeIf { it.isNotBlank() } ?: return null
        val body = buildJsonObject {
            put("operationName", "ViewerBenefits")
            put("query", QUERY)
            putJsonObject("variables") { put("login", channelLogin.lowercase()) }
        }
        val text = http.postGql(gqlUrl, clientId, body, auth = token)
        return parse(text)
    }

    companion object {
        val QUERY = """
            query ViewerBenefits(${'$'}login: String!) {
              currentUser { id hasTurbo }
              user(login: ${'$'}login) { id self { subscriptionBenefit { id tier purchasedWithPrime gift { isGift } } } }
            }
        """.trimIndent()

        /**
         * Reads the answer. A logged-in answer has `currentUser` set; then a `null` `subscriptionBenefit` means "not
         * subscribed". Without `currentUser` (token not accepted for this) nothing is known.
         */
        fun parse(text: String): ViewerBenefits {
            val root = runCatching { TwitchJson.parseToJsonElement(text) as? JsonObject }.getOrNull()
                ?: return ViewerBenefits(subscribed = null, turbo = null)
            val data = root["data"] as? JsonObject ?: return ViewerBenefits(subscribed = null, turbo = null)
            val me = data["currentUser"] as? JsonObject
            val turbo = (me?.get("hasTurbo") as? JsonPrimitive)?.booleanOrNull
            val self = (data["user"] as? JsonObject)?.get("self")
            val errorsOnSelf = (root["errors"] as? JsonArray).orEmpty().any { e ->
                val path = ((e as? JsonObject)?.get("path") as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.orEmpty()
                "user" in path
            }
            val subscribed: Boolean?
            var tier: String? = null
            var prime: Boolean? = null
            var gift: Boolean? = null
            when {
                me == null || errorsOnSelf || self !is JsonObject -> subscribed = null
                else -> {
                    val benefit = self["subscriptionBenefit"]
                    if (benefit is JsonObject) {
                        subscribed = true
                        tier = (benefit["tier"] as? JsonPrimitive)?.contentOrNull
                        prime = (benefit["purchasedWithPrime"] as? JsonPrimitive)?.booleanOrNull
                        gift = ((benefit["gift"] as? JsonObject)?.get("isGift") as? JsonPrimitive)?.booleanOrNull
                    } else {
                        subscribed = if (benefit == null || benefit is JsonNull) false else null
                    }
                }
            }
            return ViewerBenefits(subscribed, tier, prime, gift, turbo)
        }
    }
}

/**
 * Whether a stream is ad-free for the twitch.tv login (and so needs neither the proxy nor backup streams): the
 * playback token or the subscription/Turbo answer (Twitch's API, else the website), whichever says ad-free.
 *
 * - The token says ad-free → ad-free.
 * - Otherwise the subscription answer decides: subscribed or Turbo → ad-free, even when the token explicitly says
 *   "not subscribed". Since late 2026 the token says that for subscribed viewers too, yet Twitch serves them no ads
 *   (checked: a subscribed channel played directly had none), so the account's answer is the one to go by. Should
 *   Twitch serve an ad anyway, the ad filter still runs on direct streams.
 * - The login wasn't used (anonymous token) → never ad-free: the subscription can't apply.
 */
object AdFreeDecision {
    fun decide(token: AccessTokenInfo?, authenticated: Boolean, benefits: ViewerBenefits?): AdFreeReason? {
        if (!authenticated) return null
        token?.adFree?.let { return it }
        return when {
            benefits?.turbo == true -> AdFreeReason.Turbo
            benefits?.subscribed == true -> AdFreeReason.Subscriber
            else -> null
        }
    }

    /** The token explicitly says not subscribed and no Turbo while [decide] still finds the stream ad-free (for the log). */
    fun tokenDisagrees(token: AccessTokenInfo?, authenticated: Boolean, benefits: ViewerBenefits?): Boolean =
        token != null && token.adFree == null && (token.subscriber != null || token.turbo != null) &&
            decide(token, authenticated, benefits) != null

    /** Whether the website answer agrees with an ad-free [reason] from the token (for the log); null = can't tell. */
    fun confirms(reason: AdFreeReason, benefits: ViewerBenefits?): Boolean? = when (reason) {
        AdFreeReason.Turbo -> benefits?.turbo
        AdFreeReason.Subscriber -> benefits?.subscribed
        AdFreeReason.NoAds -> null
    }
}
