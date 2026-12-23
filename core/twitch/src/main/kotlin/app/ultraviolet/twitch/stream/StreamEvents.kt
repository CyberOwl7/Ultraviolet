package app.ultraviolet.twitch.stream

import app.ultraviolet.twitch.eventsub.EventSubMessage
import app.ultraviolet.twitch.eventsub.SubscriptionSpec
import app.ultraviolet.twitch.helix.Poll
import app.ultraviolet.twitch.helix.Prediction
import app.ultraviolet.twitch.helix.Redemption
import app.ultraviolet.twitch.bool
import app.ultraviolet.twitch.int
import app.ultraviolet.twitch.long
import app.ultraviolet.twitch.objects
import app.ultraviolet.twitch.publicapi.ChannelPoints
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.time.Duration
import java.time.Instant

/**
 * What happens on the user's own channel, from EventSub: polls, predictions, channel point redemptions, ad breaks,
 * follows, subs, cheers, raids and going live/offline.
 *
 * Types, versions, conditions and payloads as documented at https://dev.twitch.tv/docs/eventsub/reference
 * (checked 2026-11-23).
 */
sealed interface StreamEvent {
    /** When it happened (the notification's timestamp). */
    val at: String

    enum class Phase { BEGIN, PROGRESS, LOCK, END }

    data class PollUpdate(val phase: Phase, val poll: Poll, override val at: String) : StreamEvent
    data class PredictionUpdate(val phase: Phase, val prediction: Prediction, override val at: String) : StreamEvent

    /**
     * A channel point reward or a power-up. [kind] is null for the streamer's own rewards; else what it is: one of
     * Twitch's power-up types (ChannelPoints.powerUpType), [CUSTOM_POWER_UP] or [GOAL] (points given to a community
     * goal, named in the reward's title). [bits]: its price, when it was paid in Bits and Twitch said how many.
     * [emote]: the emote a celebration shows or an unlock gave.
     */
    data class RedemptionAdded(
        val redemption: Redemption,
        override val at: String,
        val kind: String? = null,
        val bits: Long? = null,
        val emote: String? = null,
    ) : StreamEvent {
        companion object {
            const val CUSTOM_POWER_UP = "CUSTOM"
            const val GOAL = "GOAL"
        }
    }
    data class AdBreakBegan(
        val durationSeconds: Int,
        val startedAt: String,
        val isAutomatic: Boolean,
        val requesterName: String,
        override val at: String,
    ) : StreamEvent

    data class Followed(val user: User, override val at: String) : StreamEvent
    /** A first-time sub (resubs are [Resubscribed]); [isGift] for each sub of a gift. */
    data class Subscribed(val user: User, val tier: String, val isGift: Boolean, override val at: String) : StreamEvent
    data class Resubscribed(
        val user: User,
        val tier: String,
        val cumulativeMonths: Int,
        val streakMonths: Int?,
        val message: String,
        override val at: String,
    ) : StreamEvent

    /** [gifter] is null for anonymous gifts. */
    data class GiftedSubs(val gifter: User?, val total: Int, val tier: String, val cumulativeTotal: Int?, override val at: String) :
        StreamEvent

    /** [user] is null for anonymous cheers. */
    data class Cheered(val user: User?, val bits: Int, val message: String, override val at: String) : StreamEvent
    data class RaidReceived(val from: User, val viewers: Int, override val at: String) : StreamEvent
    /** The user's own raid went out (after the countdown or "Raid now"). */
    data class RaidSent(val to: User, val viewers: Int, override val at: String) : StreamEvent
    data class StreamOnline(val type: String, val startedAt: String, override val at: String) : StreamEvent
    data class StreamOffline(override val at: String) : StreamEvent

    data class User(val id: String, val login: String, val name: String)
}

object StreamEvents {
    /** Twitch's own rewards and power-ups (highlight, emote unlocks, message effect, celebration, ...). */
    const val AUTOMATIC_REDEMPTION = "channel.channel_points_automatic_reward_redemption.add"
    /** The channel's own power-ups, bought with Bits. */
    const val CUSTOM_POWER_UP = "channel.custom_power_up_redemption.add"

    /**
     * Everything the stream manager listens to on [broadcasterId]'s channel. The token must belong to that
     * broadcaster: polls/predictions/redemptions/ads/subs/cheers need its channel scopes, `channel.follow` v2 takes
     * the broadcaster as moderator.
     */
    fun specs(broadcasterId: String): List<SubscriptionSpec> {
        val b = mapOf("broadcaster_user_id" to broadcasterId)
        return listOf(
            SubscriptionSpec("channel.poll.begin", "1", b),
            SubscriptionSpec("channel.poll.progress", "1", b),
            SubscriptionSpec("channel.poll.end", "1", b),
            SubscriptionSpec("channel.prediction.begin", "1", b),
            SubscriptionSpec("channel.prediction.progress", "1", b),
            SubscriptionSpec("channel.prediction.lock", "1", b),
            SubscriptionSpec("channel.prediction.end", "1", b),
            SubscriptionSpec("channel.channel_points_custom_reward_redemption.add", "1", b),
            // Version 1: the second one leaves the power-ups bought with Bits out.
            SubscriptionSpec(AUTOMATIC_REDEMPTION, "1", b),
            SubscriptionSpec(CUSTOM_POWER_UP, "1", b),
            SubscriptionSpec("channel.ad_break.begin", "1", b),
            SubscriptionSpec("channel.follow", "2", b + ("moderator_user_id" to broadcasterId)),
            SubscriptionSpec("channel.subscribe", "1", b),
            SubscriptionSpec("channel.subscription.message", "1", b),
            SubscriptionSpec("channel.subscription.gift", "1", b),
            SubscriptionSpec("channel.cheer", "1", b),
            SubscriptionSpec("channel.raid", "1", mapOf("to_broadcaster_user_id" to broadcasterId)),
            SubscriptionSpec("channel.raid", "1", mapOf("from_broadcaster_user_id" to broadcasterId)),
            SubscriptionSpec("stream.online", "1", b),
            SubscriptionSpec("stream.offline", "1", b),
        )
    }

    /** The typed event, or null for types this doesn't know (or a payload too broken to use). */
    fun parse(n: EventSubMessage.Notification): StreamEvent? = runCatching { parseOrThrow(n) }.getOrNull()

    private fun parseOrThrow(n: EventSubMessage.Notification): StreamEvent? {
        val e = n.event
        val at = n.timestamp
        return when (n.subscriptionType) {
            "channel.poll.begin" -> StreamEvent.PollUpdate(StreamEvent.Phase.BEGIN, e.toPoll("ACTIVE"), at)
            "channel.poll.progress" -> StreamEvent.PollUpdate(StreamEvent.Phase.PROGRESS, e.toPoll("ACTIVE"), at)
            "channel.poll.end" -> StreamEvent.PollUpdate(StreamEvent.Phase.END, e.toPoll(e.str("status").uppercase()), at)
            "channel.prediction.begin" -> StreamEvent.PredictionUpdate(StreamEvent.Phase.BEGIN, e.toPrediction("ACTIVE"), at)
            "channel.prediction.progress" -> StreamEvent.PredictionUpdate(StreamEvent.Phase.PROGRESS, e.toPrediction("ACTIVE"), at)
            "channel.prediction.lock" -> StreamEvent.PredictionUpdate(StreamEvent.Phase.LOCK, e.toPrediction("LOCKED"), at)
            "channel.prediction.end" ->
                StreamEvent.PredictionUpdate(StreamEvent.Phase.END, e.toPrediction(e.str("status").uppercase()), at)
            "channel.channel_points_custom_reward_redemption.add" -> {
                val reward = e.obj("reward")
                StreamEvent.RedemptionAdded(
                    Redemption(
                        id = e.str("id"),
                        userId = e.str("user_id"),
                        userLogin = e.str("user_login"),
                        userName = e.str("user_name"),
                        userInput = e.str("user_input"),
                        status = e.str("status").uppercase().ifEmpty { "UNFULFILLED" },
                        redeemedAt = e.str("redeemed_at"),
                        reward = Redemption.Reward(
                            id = reward.str("id"),
                            title = reward.str("title"),
                            prompt = reward.str("prompt"),
                            cost = reward.long("cost") ?: 0,
                        ),
                    ),
                    at,
                )
            }
            AUTOMATIC_REDEMPTION -> {
                val reward = e.obj("reward")
                val kind = ChannelPoints.powerUpType(reward.str("type"))
                val cost = reward.long("cost") ?: 0
                val inBits = kind in ChannelPoints.BITS_POWER_UP_TYPES
                StreamEvent.RedemptionAdded(
                    e.toRedemption(reward, points = if (inBits) 0 else cost),
                    at,
                    kind = kind,
                    bits = cost.takeIf { inBits && it > 0 },
                    emote = reward.obj("unlocked_emote").str("name").ifEmpty { null },
                )
            }
            CUSTOM_POWER_UP -> {
                val powerUp = e.obj("custom_power_up")
                StreamEvent.RedemptionAdded(
                    e.toRedemption(powerUp, points = 0),
                    at,
                    kind = StreamEvent.RedemptionAdded.CUSTOM_POWER_UP,
                    bits = powerUp.long("bits")?.takeIf { it > 0 },
                )
            }
            "channel.ad_break.begin" -> StreamEvent.AdBreakBegan(
                durationSeconds = e.int("duration_seconds") ?: 0,
                startedAt = e.str("started_at"),
                isAutomatic = e.bool("is_automatic") ?: false,
                requesterName = e.str("requester_user_name"),
                at = at,
            )
            "channel.follow" -> StreamEvent.Followed(e.user("user")!!, at)
            "channel.subscribe" -> StreamEvent.Subscribed(e.user("user")!!, e.str("tier"), e.bool("is_gift") ?: false, at)
            "channel.subscription.message" -> StreamEvent.Resubscribed(
                user = e.user("user")!!,
                tier = e.str("tier"),
                cumulativeMonths = e.int("cumulative_months") ?: 0,
                streakMonths = e.int("streak_months"),
                message = e.obj("message").str("text"),
                at = at,
            )
            "channel.subscription.gift" -> StreamEvent.GiftedSubs(
                gifter = if (e.bool("is_anonymous") == true) null else e.user("user"),
                total = e.int("total") ?: 0,
                tier = e.str("tier"),
                cumulativeTotal = e.int("cumulative_total"),
                at = at,
            )
            "channel.cheer" -> StreamEvent.Cheered(
                user = if (e.bool("is_anonymous") == true) null else e.user("user"),
                bits = e.int("bits") ?: 0,
                message = e.str("message"),
                at = at,
            )
            "channel.raid" -> {
                val viewers = e.int("viewers") ?: 0
                // Both raid subscriptions deliver this type; the condition says which direction this one was.
                if (n.condition["to_broadcaster_user_id"].isNullOrEmpty()) {
                    StreamEvent.RaidSent(e.user("to_broadcaster_user")!!, viewers, at)
                } else {
                    StreamEvent.RaidReceived(e.user("from_broadcaster_user")!!, viewers, at)
                }
            }
            "stream.online" -> StreamEvent.StreamOnline(e.str("type"), e.str("started_at"), at)
            "stream.offline" -> StreamEvent.StreamOffline(at)
            else -> null
        }
    }

    /** A power-up's redemption: always done, so it never waits in the streamer's queue. */
    private fun JsonObject.toRedemption(reward: JsonObject, points: Long) = Redemption(
        id = str("id"),
        userId = str("user_id"),
        userLogin = str("user_login"),
        userName = str("user_name"),
        userInput = str("user_input").ifEmpty { obj("message").str("text") },
        status = "FULFILLED",
        redeemedAt = str("redeemed_at"),
        reward = Redemption.Reward(id = reward.str("id"), title = reward.str("title"), prompt = reward.str("prompt"), cost = points),
    )

    private fun JsonObject.toPoll(status: String): Poll {
        val started = str("started_at")
        return Poll(
            id = str("id"),
            title = str("title"),
            choices = objects("choices").map { c ->
                Poll.Choice(c.str("id"), c.str("title"), c.int("votes") ?: 0, c.int("channel_points_votes") ?: 0)
            },
            channelPointsVotingEnabled = obj("channel_points_voting").bool("is_enabled") ?: false,
            channelPointsPerVote = obj("channel_points_voting").int("amount_per_vote") ?: 0,
            status = status,
            duration = secondsBetween(started, str("ends_at")),
            startedAt = started,
            endedAt = str("ended_at").ifEmpty { null },
        )
    }

    private fun JsonObject.toPrediction(status: String): Prediction {
        val started = str("started_at")
        return Prediction(
            id = str("id"),
            title = str("title"),
            winningOutcomeId = str("winning_outcome_id").ifEmpty { null },
            outcomes = objects("outcomes").map { o ->
                Prediction.Outcome(
                    id = o.str("id"),
                    title = o.str("title"),
                    users = o.int("users") ?: 0,
                    channelPoints = o.long("channel_points") ?: 0,
                    color = o.str("color").uppercase(),
                )
            },
            predictionWindow = secondsBetween(started, str("locks_at")),
            status = status,
            createdAt = started,
            endedAt = str("ended_at").ifEmpty { null },
            lockedAt = str("locked_at").ifEmpty { null },
        )
    }

    private fun secondsBetween(from: String, to: String): Int =
        runCatching { Duration.between(Instant.parse(from), Instant.parse(to)).seconds.toInt() }.getOrDefault(0)

    private fun JsonObject.user(prefix: String): StreamEvent.User? {
        val id = str("${prefix}_id").ifEmpty { return null }
        return StreamEvent.User(id, str("${prefix}_login"), str("${prefix}_name").ifEmpty { str("${prefix}_login") })
    }

    // Empty where the shared readers of the same name give null: most fields here are plain text.
    private fun JsonObject.str(key: String): String = (this[key] as? JsonPrimitive)?.contentOrNull.orEmpty()
    private fun JsonObject.obj(key: String): JsonObject = (this[key] as? JsonObject) ?: JsonObject(emptyMap())
}
