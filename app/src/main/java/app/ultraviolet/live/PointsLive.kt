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

    fun apply(points: ChannelPoints?, event: LiveEvent, channelId: String): ChannelPoints? {
        val base = points ?: ChannelPoints(channelId, balance = null, claimId = null, rewards = emptyMap())
        return when {
            event is LiveEvent.ClaimAvailable && event.channelId == channelId -> base.copy(claimId = event.claimId)
            event is LiveEvent.PointsEarned && event.channelId == channelId -> base.copy(
                balance = event.balance ?: base.balance?.plus(event.amount),
                // Claimed (here, on Twitch's page or on another device): nothing waits any more.
                claimId = if (event.reason.equals(CLAIM, ignoreCase = true)) null else base.claimId,
            )
            event is LiveEvent.PointsSpent && event.channelId == channelId -> base.copy(balance = event.balance)
            else -> points
        }
    }
}
