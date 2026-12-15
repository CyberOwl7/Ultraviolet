package app.ultraviolet.playback

import app.ultraviolet.twitch.auth.Scopes
import app.ultraviolet.twitch.helix.SubscriptionCheck
import app.ultraviolet.twitch.helix.checkUserSubscription
import app.ultraviolet.twitch.helix.HelixClient
import java.util.concurrent.ConcurrentHashMap

/** The app's Twitch login as the subscription check needs it. */
data class HelixViewer(val userId: String, val login: String, val grantedSubscriptions: Boolean)

/**
 * Twitch's official subscription read (Helix `GET /subscriptions/user`) for the ad-free decision. Asked only when
 * the app's login ([viewer]) has the `user:read:subscriptions` scope and is the same account as the twitch.tv login
 * ([webLogin]) whose playback token decides ads; otherwise null (the website's read is used). Channel IDs are looked
 * up once per login name (`GET /users`). Caching of the answers is AdFreeBenefits'.
 */
class SubscriptionLookups(
    private val helix: () -> HelixClient,
    private val viewer: () -> HelixViewer?,
    private val webLogin: () -> String?,
) : OfficialSubscriptions {
    private val ids = ConcurrentHashMap<String, String>()

    override suspend fun check(channelLogin: String): SubscriptionCheck? {
        val me = viewer()?.takeIf { it.grantedSubscriptions } ?: return null
        if (!me.login.equals(webLogin() ?: return null, ignoreCase = true)) return null
        val login = channelLogin.lowercase()
        val client = helix()
        val broadcasterId = ids[login] ?: client.getUsers(logins = listOf(login)).firstOrNull()?.id?.also { ids[login] = it } ?: return null
        return client.checkUserSubscription(broadcasterId, me.userId)
    }

    companion object {
        fun granted(missingScopes: Collection<String>) = Scopes.SUBSCRIPTIONS !in missingScopes
    }
}
