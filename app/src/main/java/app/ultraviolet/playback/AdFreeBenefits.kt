package app.ultraviolet.playback

import app.ultraviolet.debug.DebugLog
import app.ultraviolet.twitch.catching
import app.ultraviolet.twitch.gql.ViewerBenefits
import app.ultraviolet.twitch.gql.ViewerBenefitsGql
import app.ultraviolet.twitch.helix.SubscriptionCheck
import app.ultraviolet.twitch.orElse
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.supervisorScope
import java.util.concurrent.ConcurrentHashMap

/** Asks whether the twitch.tv login is subscribed to a channel / has Turbo; null = unknown. Never throws. */
fun interface BenefitsLookup {
    suspend fun lookup(channelLogin: String): ViewerBenefits?
}

/**
 * Twitch's official answer to "is the viewer subscribed to this channel" (Helix, see SubscriptionLookups); null when
 * it can't be asked (no `user:read:subscriptions` scope yet, or the app's login isn't the twitch.tv login).
 */
fun interface OfficialSubscriptions {
    suspend fun check(channelLogin: String): SubscriptionCheck?
}

/**
 * The viewer's subscription / Turbo per channel, cached so a stream start, a fresh URL after a token expiry or a
 * reconnect don't each ask again: a known answer for [KNOWN_MS], a failure is not asked again for [FAILED_MS].
 * Owned by WebLoginStore, which empties it when the login changes.
 *
 * Sources: Twitch's official API ([official], Helix `GET /subscriptions/user`) first when it can be asked, the
 * website's read ([ViewerBenefitsGql]) as the fallback for the subscription and always for Turbo (Helix has no
 * Turbo read). Both are asked at the same time; an official "subscribed" doesn't wait for the website.
 */
class AdFreeBenefits(
    private val gql: ViewerBenefitsGql,
    private val now: () -> Long = System::currentTimeMillis,
    private val official: OfficialSubscriptions? = null,
) : BenefitsLookup {
    private data class Entry(val at: Long, val benefits: ViewerBenefits?)

    private val cache = ConcurrentHashMap<String, Entry>()
    /** Counts the logins ([clear]). */
    @Volatile private var account = 0
    private val _tiers = MutableStateFlow<Map<String, String>>(emptyMap())

    /** Channel login (lower case) -> the subscription tier ("1000"/"2000"/"3000", or "prime") last learned. */
    val tiers: StateFlow<Map<String, String>> = _tiers.asStateFlow()

    override suspend fun lookup(channelLogin: String): ViewerBenefits? {
        if (!gql.hasLogin) return null
        val key = channelLogin.lowercase()
        cache[key]?.let { e ->
            val maxAge = if (e.benefits == null || e.benefits.unknown) FAILED_MS else KNOWN_MS
            if (now() - e.at < maxAge) return e.benefits
        }
        val asked = account
        val benefits = ask(key)
        // The login changed meanwhile: the answer is the one before's.
        if (asked != account) return benefits
        cache[key] = Entry(now(), benefits)
        if (benefits != null) {
            val source = if (benefits.official) "Twitch API" else "website"
            DebugLog.log(TAG, "Subscription/Turbo check ($source): subscribed=${benefits.subscribed}, tier=${benefits.tier}, turbo=${benefits.turbo}")
            val tier = when {
                benefits.subscribed != true -> null
                benefits.prime == true -> PRIME
                else -> benefits.tier?.takeIf { it.isNotBlank() }
            }
            _tiers.update { if (tier != null) it + (key to tier) else it - key }
        }
        return benefits
    }

    private suspend fun ask(login: String): ViewerBenefits? = supervisorScope {
        val web = async { gql.benefits(login) }
        val check = catching {
            official?.check(login)
        }.orElse { e ->
            DebugLog.warn(TAG, "Official subscription check failed (${e.javaClass.simpleName})")
            null
        }
        when (check) {
            is SubscriptionCheck.Subscribed -> {
                // Ad-free either way; Turbo only if the website already answered.
                val w = if (web.isCompleted) web.answer() else null
                web.cancel()
                ViewerBenefits(
                    subscribed = true,
                    tier = check.subscription.tier.ifBlank { null },
                    prime = w?.prime,
                    gift = check.subscription.isGift,
                    turbo = w?.turbo,
                    official = true,
                )
            }
            // Official "not subscribed" wins over the website; Turbo still comes from there.
            SubscriptionCheck.NotSubscribed -> ViewerBenefits(subscribed = false, turbo = web.answer()?.turbo, official = true)
            is SubscriptionCheck.Unknown, null -> {
                if (check is SubscriptionCheck.Unknown) DebugLog.log(TAG, "Official subscription check: no answer (HTTP ${check.status})")
                web.answer()
            }
        }
    }

    private suspend fun Deferred<ViewerBenefits?>.answer(): ViewerBenefits? = catching {
        await()
    }.orElse { e ->
        DebugLog.warn(TAG, "Subscription/Turbo check failed (${e.javaClass.simpleName})")
        null
    }

    /**
     * Empties the cache whenever [account] changes after its first value: the app's own login (whose Helix answers
     * are cached here) switched account, logged out, or gained / lost the subscription permission. Runs until
     * cancelled.
     */
    suspend fun followAccount(account: Flow<Any?>) {
        account.distinctUntilChanged().drop(1).collect {
            DebugLog.log(TAG, "App login changed: subscription answers forgotten")
            clear()
        }
    }

    /** A new or no twitch.tv login: nothing known any more. */
    fun clear() {
        account++
        cache.clear()
        _tiers.value = emptyMap()
    }

    companion object {
        private const val TAG = "playback"
        private const val KNOWN_MS = 30 * 60_000L
        private const val FAILED_MS = 2 * 60_000L
        /** In [tiers]: subscribed with Prime Gaming (the website says so; Helix doesn't). */
        const val PRIME = "prime"
    }
}
