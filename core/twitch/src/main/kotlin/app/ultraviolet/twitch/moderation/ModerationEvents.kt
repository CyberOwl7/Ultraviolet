package app.ultraviolet.twitch.moderation

import app.ultraviolet.twitch.eventsub.EventSubClient
import app.ultraviolet.twitch.eventsub.EventSubEvent
import app.ultraviolet.twitch.eventsub.SubscriptionSpec
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.mapNotNull

/** What [ModerationEvents.events] emits. */
sealed interface ModFeedEvent {
    /** All subscriptions that Twitch accepted are active (again, after a reconnect). */
    data object Connected : ModFeedEvent
    data class Event(val event: ModEvent) : ModFeedEvent
    /** Twitch refused one subscription type, e.g. because the user lost mod status or a scope is missing. */
    data class Failed(val type: String, val reason: String) : ModFeedEvent
}

/**
 * A channel's moderation events (mod log, AutoMod queue, unban requests, suspicious users, shield mode) over the
 * app's one shared EventSub connection. Collecting twice is cheap: EventSubClient ref-counts identical
 * subscriptions, so Twitch sees each one once.
 */
class ModerationEvents(private val eventSub: EventSubClient) {
    /** [types]: type to version (see [ModTypes]). */
    fun events(channelId: String, moderatorId: String, types: Map<String, String> = ModTypes.all): Flow<ModFeedEvent> {
        val condition = mapOf("broadcaster_user_id" to channelId, "moderator_user_id" to moderatorId)
        val specs = types.map { (type, version) -> SubscriptionSpec(type, version, condition) }
        return eventSub.subscribe(specs).mapNotNull { event ->
            when (event) {
                EventSubEvent.Subscribed -> ModFeedEvent.Connected
                is EventSubEvent.Failed -> ModFeedEvent.Failed(event.spec.type, event.reason)
                is EventSubEvent.Notification -> runCatching {
                    ModEventParser.parse(event.message.subscriptionType, event.message.event, event.message.timestamp)
                }.getOrNull()?.let { ModFeedEvent.Event(it) }
            }
        }
    }
}
