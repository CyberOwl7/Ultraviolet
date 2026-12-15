package app.ultraviolet.twitch.helix

import app.ultraviolet.twitch.TwitchApiException
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** The logged-in user's subscription to a channel, as Helix `GET /subscriptions/user` answers it. */
@Serializable
data class UserSubscription(
    @SerialName("broadcaster_id") val broadcasterId: String = "",
    @SerialName("broadcaster_login") val broadcasterLogin: String = "",
    @SerialName("broadcaster_name") val broadcasterName: String = "",
    @SerialName("is_gift") val isGift: Boolean = false,
    /** "1000", "2000" or "3000". */
    val tier: String = "",
)

/** What Twitch's official API says about the user's subscription to one channel. */
sealed interface SubscriptionCheck {
    data class Subscribed(val subscription: UserSubscription) : SubscriptionCheck
    data object NotSubscribed : SubscriptionCheck
    /** Twitch couldn't say (403: "some subscription products aren't available through the API", or an error). */
    data class Unknown(val status: Int) : SubscriptionCheck
}

/**
 * Whether [userId] (the logged-in user; Twitch requires the token's own ID) subscribes to [broadcasterId]:
 * `GET /subscriptions/user`, scope `user:read:subscriptions`. Documented answers: 200 with one entry = subscribed
 * (tier, gift), 404 = not subscribed, 403 = some subscription products aren't available through the API, 401 = the
 * token lacks the scope. Only 200 and 404 are an answer; the rest is [SubscriptionCheck.Unknown]. Network
 * failures still throw. Turbo isn't covered by this endpoint.
 */
suspend fun HelixClient.checkUserSubscription(broadcasterId: String, userId: String): SubscriptionCheck = try {
    val sub = get<HelixData<UserSubscription>>("subscriptions/user") {
        addQueryParameter("broadcaster_id", broadcasterId)
        addQueryParameter("user_id", userId)
    }.data.firstOrNull()
    if (sub != null) SubscriptionCheck.Subscribed(sub) else SubscriptionCheck.Unknown(200)
} catch (e: TwitchApiException) {
    if (e.status == 404) SubscriptionCheck.NotSubscribed else SubscriptionCheck.Unknown(e.status)
}
