package app.ultraviolet.live

import android.content.Context
import app.ultraviolet.debug.DebugLog
import app.ultraviolet.mod.ModFeeds
import app.ultraviolet.mod.ModRoles
import app.ultraviolet.twitch.catching
import app.ultraviolet.twitch.chat.ChatEvent
import app.ultraviolet.twitch.eventsub.EventSubClient
import app.ultraviolet.twitch.eventsub.EventSubEvent
import app.ultraviolet.twitch.live.ChannelEventCards
import app.ultraviolet.twitch.moderation.ModEventCards
import app.ultraviolet.twitch.moderation.ModEventParser
import app.ultraviolet.twitch.stream.ChannelChanges
import app.ultraviolet.twitch.stream.StreamEvents
import app.ultraviolet.ui.mod.describeAction
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton

/**
 * What Twitch tells only a channel's owner and moderators, as lines for its chat: follows, what moderators and AutoMod do
 * and, on the user's own channel, ad breaks, new and ended subs, reward changes and charity campaigns. Nothing for other
 * channels: what every viewer may know comes from [LiveChannelEvents].
 */
@Singleton
class ChannelActivity @Inject constructor(
    @ApplicationContext private val context: Context,
    private val eventSub: EventSubClient,
    private val roles: ModRoles,
    private val modFeeds: ModFeeds,
) {
    /** Whether [channelId]'s mod log is told in its chat, which then says who was timed out and by whom. */
    suspend fun tellsModLog(channelId: String): Boolean = catching { roles.canModerate(channelId) }.getOrDefault(false)

    /** Those lines for [channelId], read as [userId]; [cards] is the one LiveChannelEvents.chatEvents gets too. */
    fun chatEvents(channelId: String, userId: String, cards: ChannelEventCards): Flow<ChatEvent> = channelFlow {
        if (!tellsModLog(channelId)) return@channelFlow
        val modCards = ModEventCards(channelId) { describeAction(context, it) }
        launch(start = CoroutineStart.UNDISPATCHED) {
            modFeeds.events(channelId).collect { e -> modCards.of(e)?.let { send(it) } }
        }
        launch { modFeeds.follow(channelId) }
        eventSub.subscribe(ChannelChanges.specs(channelId, userId)).collect { event ->
            when (event) {
                is EventSubEvent.Notification -> {
                    val n = event.message
                    val card = StreamEvents.parse(n)?.let(cards::of)
                        ?: ChannelChanges.parse(n)?.let(cards::of)
                        ?: catching { ModEventParser.parse(n.subscriptionType, n.event, n.timestamp) }.getOrNull()?.let(modCards::of)
                    card?.let { send(it) }
                }
                is EventSubEvent.Failed -> DebugLog.log("live", "Not shown in chat: ${event.spec.type} (${event.reason})")
                EventSubEvent.Subscribed -> Unit
            }
        }
    }
}
