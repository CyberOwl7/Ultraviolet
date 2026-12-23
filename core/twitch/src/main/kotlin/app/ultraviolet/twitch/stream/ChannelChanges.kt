package app.ultraviolet.twitch.stream

import app.ultraviolet.twitch.bool
import app.ultraviolet.twitch.chat.ChatParser
import app.ultraviolet.twitch.eventsub.EventSubMessage
import app.ultraviolet.twitch.eventsub.SubscriptionSpec
import app.ultraviolet.twitch.int
import app.ultraviolet.twitch.long
import app.ultraviolet.twitch.moderation.ModTypes
import app.ultraviolet.twitch.obj
import app.ultraviolet.twitch.str
import kotlinx.serialization.json.JsonObject

/** More of what EventSub says about a channel than [StreamEvent] has, only for lines in its chat. */
sealed interface ChannelChange {
    /** The stream's title and category now. */
    data class Info(val title: String, val category: String) : ChannelChange
    data class SubscriptionEnded(val userId: String, val login: String, val name: String, val isGift: Boolean, val at: String) : ChannelChange
    data class RewardListed(val added: Boolean, val rewardId: String, val title: String, val cost: Long) : ChannelChange
    data class RewardUpdated(val rewardId: String, val title: String, val cost: Long, val enabled: Boolean, val paused: Boolean) : ChannelChange
    /** The streamer or a moderator marked a redemption as done, or [refunded] it. */
    data class RedemptionDone(val id: String, val userName: String, val title: String, val refunded: Boolean) : ChannelChange
    /** [amount]: the goal at the start, what was raised at the end ("1000.00 USD"). */
    data class Charity(val id: String, val started: Boolean, val name: String, val amount: String) : ChannelChange
    /** Another channel gave this one a shoutout. */
    data class ShoutoutReceived(val userId: String, val login: String, val name: String, val viewers: Int, val at: String) : ChannelChange
}

/** Types, versions, conditions and payloads as in Twitch's EventSub reference (checked 2026-12-23). */
object ChannelChanges {
    private const val INFO = "channel.update"
    private const val SUB_END = "channel.subscription.end"
    private const val REWARD = "channel.channel_points_custom_reward"
    private const val REDEMPTION = "channel.channel_points_custom_reward_redemption.update"
    private const val CHARITY = "channel.charity_campaign"
    private const val SHOUTOUT_RECEIVED = "channel.shoutout.receive"

    /** Of [StreamEvents], what a chat shows that neither its own notices nor Hermes' redemptions have. */
    private val fromStreamEvents = setOf("channel.ad_break.begin", "channel.subscribe", "stream.online", "stream.offline")

    /**
     * What to listen to for the chat of [channelId], which [userId] moderates or owns. Parsed by [parse], [StreamEvents] or
     * ModEventParser. Some need scopes that logins from before they were asked for lack (Scopes.chatEvents): those are
     * refused, the others work.
     */
    fun specs(channelId: String, userId: String): List<SubscriptionSpec> {
        val b = mapOf("broadcaster_user_id" to channelId)
        val asModerator = b + ("moderator_user_id" to userId)
        val moderated = listOf(SubscriptionSpec("channel.follow", "2", asModerator), SubscriptionSpec(SHOUTOUT_RECEIVED, "1", asModerator)) +
            ModTypes.chatOnly.map { (type, version) -> SubscriptionSpec(type, version, asModerator) }
        if (channelId != userId) return moderated
        return moderated + StreamEvents.specs(channelId).filter { it.type in fromStreamEvents } + SubscriptionSpec(INFO, "2", b) +
            listOf(SUB_END, "$REWARD.add", "$REWARD.update", "$REWARD.remove", REDEMPTION, "$CHARITY.start", "$CHARITY.stop")
                .map { SubscriptionSpec(it, "1", b) }
    }

    /** The change [n] tells of, or null for other types (or a payload too broken to use). */
    fun parse(n: EventSubMessage.Notification): ChannelChange? = runCatching {
        val e = n.event
        when (n.subscriptionType) {
            INFO -> ChannelChange.Info(e.str("title").orEmpty(), e.str("category_name").orEmpty())
            SUB_END -> ChannelChange.SubscriptionEnded(e.str("user_id")!!, e.str("user_login").orEmpty(), e.name("user"), e.bool("is_gift") == true, n.timestamp)
            "$REWARD.add", "$REWARD.remove" ->
                ChannelChange.RewardListed(n.subscriptionType.endsWith("add"), e.str("id")!!, e.str("title").orEmpty(), e.long("cost") ?: 0)
            "$REWARD.update" -> ChannelChange.RewardUpdated(
                e.str("id")!!, e.str("title").orEmpty(), e.long("cost") ?: 0, enabled = e.bool("is_enabled") != false, paused = e.bool("is_paused") == true,
            )
            REDEMPTION -> when (e.str("status")?.lowercase()) {
                "fulfilled" -> false
                "canceled" -> true
                else -> null
            }?.let { ChannelChange.RedemptionDone(e.str("id")!!, e.name("user"), e.obj("reward")?.str("title").orEmpty(), refunded = it) }
            "$CHARITY.start" -> ChannelChange.Charity(e.str("id")!!, true, e.str("charity_name").orEmpty(), e.amount("target_amount"))
            "$CHARITY.stop" -> ChannelChange.Charity(e.str("id")!!, false, e.str("charity_name").orEmpty(), e.amount("current_amount"))
            SHOUTOUT_RECEIVED -> ChannelChange.ShoutoutReceived(
                e.str("from_broadcaster_user_id")!!, e.str("from_broadcaster_user_login").orEmpty(), e.name("from_broadcaster_user"),
                e.int("viewer_count") ?: 0, n.timestamp,
            )
            else -> null
        }
    }.getOrNull()

    private fun JsonObject.name(prefix: String) = str("${prefix}_name")?.ifBlank { null } ?: str("${prefix}_login").orEmpty()

    private fun JsonObject.amount(key: String): String =
        obj(key)?.let { a -> a.long("value")?.let { ChatParser.formatAmount(it, a.int("decimal_places") ?: 0, a.str("currency").orEmpty()) } }.orEmpty()
}
