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
            var modes: String? = null
            // Refused on this session, by type; told once Twitch answered for all of them.
            val refused = HashMap<String, String>()
            eventSub.subscribe(specs).collect { event ->
                when (event) {
                    EventSubEvent.Subscribed -> {
                        send(ChatEvent.Connected)
                        // Said out loud: without it no sub, gift, raid or announcement appears, and nothing would tell.
                        // Not when messages were refused too: chat is then read over IRC, which has them.
                        val reason = refused[ChatTypes.NOTIFICATION]
                        if (reason != null && ChatTypes.MESSAGE !in refused) send(ChatEvent.Problem(NO_NOTICES + reason))
                        refused.clear()
                    }
                    is EventSubEvent.Failed -> {
                        refused[event.spec.type] = event.reason
                        if (event.spec.type == ChatTypes.MESSAGE) send(ChatEvent.Problem(CANT_READ + event.reason))
                    }
                    is EventSubEvent.Notification -> toChatEvent(event)?.let { e ->
                        // Twitch sends the modes once per setting changed, each time all of them: one line is enough.
                        if (event.message.subscriptionType == ChatTypes.SETTINGS) {
                            val text = (e as? ChatEvent.Info)?.text
                            if (text == modes) return@let
                            modes = text
                        }
                        send(e)
                    }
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
        internal const val NO_NOTICES = "Subs, raids and announcements won't show here: "

        /** What the user's own channel adds to its chat: polls, predictions and redemptions (broadcaster scopes). */
        val OWN_CHANNEL_TYPES = listOf(
            "channel.poll.begin", "channel.poll.progress", "channel.poll.end",
            "channel.prediction.begin", "channel.prediction.progress", "channel.prediction.lock", "channel.prediction.end",
            "channel.channel_points_custom_reward_redemption.add",
            StreamEvents.AUTOMATIC_REDEMPTION, StreamEvents.CUSTOM_POWER_UP,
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
