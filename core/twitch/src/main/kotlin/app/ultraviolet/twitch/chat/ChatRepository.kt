package app.ultraviolet.twitch.chat

import app.ultraviolet.twitch.eventsub.ConnectionStatus
import app.ultraviolet.twitch.eventsub.EventSubClient
import app.ultraviolet.twitch.eventsub.EventSubEvent
import app.ultraviolet.twitch.eventsub.SubscriptionSpec
import app.ultraviolet.twitch.helix.HelixClient
import app.ultraviolet.twitch.helix.SentChatMessage
import app.ultraviolet.twitch.stream.StreamEvents
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch

/** Reading and writing one channel's chat as the logged-in user. */
class ChatRepository(private val eventSub: EventSubClient, private val helix: HelixClient) {

    /**
     * Live chat of [channelId], read as [userId]. Collect to stay connected; cancel to leave.
     *
     * Besides chat itself: the channel's Shared Chat session (no authorization needed), [ChatEvent.Reconnecting]
     * whenever the shared EventSub socket is down and waiting to reconnect, and, on the user's own channel, polls,
     * predictions and channel point redemptions ([ChatEvent.ChannelActivity]; those need the broadcaster's token,
     * Twitch doesn't give them to viewers or moderators).
     */
    fun events(channelId: String, userId: String): Flow<ChatEvent> {
        val specs = specs(channelId, userId)
        return channelFlow {
            launch(start = CoroutineStart.UNDISPATCHED) {
                // The current state is skipped: only drops from here on are news.
                eventSub.status.drop(1).distinctUntilChanged().collect { status ->
                    if (status is ConnectionStatus.Waiting) send(ChatEvent.Reconnecting(status.reason))
                }
            }
            eventSub.subscribe(specs).collect { event ->
                when (event) {
                    EventSubEvent.Subscribed -> send(ChatEvent.Connected)
                    is EventSubEvent.Failed ->
                        if (event.spec.type == ChatTypes.MESSAGE) send(ChatEvent.Problem(CANT_READ + event.reason))
                    is EventSubEvent.Notification -> toChatEvent(event)?.let { send(it) }
                }
            }
        }
    }

    private fun toChatEvent(event: EventSubEvent.Notification): ChatEvent? {
        val n = event.message
        if (n.subscriptionType in OWN_CHANNEL_TYPES) return StreamEvents.parse(n)?.let { ChatEvent.ChannelActivity(it) }
        return runCatching { ChatParser.parse(n.subscriptionType, n.event, n.timestamp) }.getOrNull()
    }

    suspend fun send(channelId: String, userId: String, text: String, replyTo: String? = null): SentChatMessage =
        helix.sendChatMessage(channelId, userId, text, replyTo)

    companion object {
        /** Starts the [ChatEvent.Problem] text when Twitch refuses the chat subscription (Twitch's reason follows). */
        const val CANT_READ = "Can't read chat: "

        /** What the user's own channel adds to its chat: polls, predictions and redemptions (broadcaster scopes). */
        val OWN_CHANNEL_TYPES = listOf(
            "channel.poll.begin", "channel.poll.progress", "channel.poll.end",
            "channel.prediction.begin", "channel.prediction.progress", "channel.prediction.lock", "channel.prediction.end",
            "channel.channel_points_custom_reward_redemption.add",
        )

        fun specs(channelId: String, userId: String): List<SubscriptionSpec> {
            val condition = mapOf("broadcaster_user_id" to channelId, "user_id" to userId)
            val chat = ChatTypes.all.map { SubscriptionSpec(it, "1", condition) }
            val own = if (channelId == userId) {
                StreamEvents.specs(channelId).filter { it.type in OWN_CHANNEL_TYPES }
            } else {
                emptyList()
            }
            return chat + SharedChatEvents.specs(channelId) + own
        }
    }
}
