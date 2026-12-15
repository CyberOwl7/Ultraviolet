package app.ultraviolet.ui.player

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import app.ultraviolet.R
import app.ultraviolet.playback.AdFreeBenefits
import app.ultraviolet.playback.PlayingChannel
import app.ultraviolet.twitch.playback.AdFreeReason
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart

/**
 * The subscription tier of the playing channel while its stream is ad-free because the user is subscribed: from
 * the cached subscription check (Twitch's API or the website), asked once more if the token alone decided.
 */
@OptIn(ExperimentalCoroutinesApi::class)
fun subscriptionTier(adFree: Flow<AdFreeReason?>, channel: Flow<PlayingChannel?>, benefits: AdFreeBenefits): Flow<String?> =
    combine(adFree, channel) { reason, c -> if (reason == AdFreeReason.Subscriber) c?.login?.lowercase() else null }
        .distinctUntilChanged()
        .flatMapLatest { login ->
            if (login == null) flowOf(null) else benefits.tiers.map { it[login] }.onStart { benefits.lookup(login) }
        }
        .distinctUntilChanged()

/** "Ad-free: subscribed", with the tier when known ("1000"/"2000"/"3000" or Prime). */
@Composable
fun adFreeSubscribedText(tier: String?): String = when (tier) {
    "1000" -> stringResource(R.string.ad_free_subscribed_tier, 1)
    "2000" -> stringResource(R.string.ad_free_subscribed_tier, 2)
    "3000" -> stringResource(R.string.ad_free_subscribed_tier, 3)
    AdFreeBenefits.PRIME -> stringResource(R.string.ad_free_subscribed_prime)
    else -> stringResource(R.string.ad_free_subscribed)
}
