package app.ultraviolet.live

import app.ultraviolet.twitch.live.LiveEvent
import app.ultraviolet.twitch.publicapi.ChannelPoints

/**
 * What the viewer's realtime points events do to a channel's points (pure; ChannelChatViewModel). Events of other
 * channels are ignored: the topic is the viewer's, for every channel at once.
 */
object PointsLive {
    /** Twitch's reason code for points from claiming the bonus chest. */
    private const val CLAIM = "CLAIM"

    fun apply(points: ChannelPoints?, event: LiveEvent, channelId: String): ChannelPoints? = when (event) {
        is LiveEvent.ClaimAvailable -> if (event.channelId != channelId) {
            points
        } else {
            (points ?: ChannelPoints(channelId, balance = null, claimId = null, rewards = emptyMap())).copy(claimId = event.claimId)
        }
        is LiveEvent.PointsEarned -> if (event.channelId != channelId) {
            points
        } else {
            val base = points ?: ChannelPoints(channelId, balance = null, claimId = null, rewards = emptyMap())
            base.copy(
                balance = event.balance ?: base.balance?.plus(event.amount),
                // Claimed (here, on Twitch's page or on another device): nothing waits any more.
                claimId = if (event.reason.equals(CLAIM, ignoreCase = true)) null else base.claimId,
            )
        }
        else -> points
    }
}
