package app.ultraviolet.twitch.live

import app.ultraviolet.twitch.bool
import app.ultraviolet.twitch.events.ApproachingTrain
import app.ultraviolet.twitch.events.TrainDetails
import app.ultraviolet.twitch.helix.Poll
import app.ultraviolet.twitch.helix.Prediction
import app.ultraviolet.twitch.helix.Redemption
import app.ultraviolet.twitch.long
import app.ultraviolet.twitch.obj
import app.ultraviolet.twitch.objects
import app.ultraviolet.twitch.publicapi.ChannelPoints
import app.ultraviolet.twitch.stream.StreamEvent
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import java.time.Instant

/** The Hermes (ex-PubSub) topics the app reads; see [HermesClient]. */
object LiveTopics {
    fun polls(channelId: String) = "polls.$channelId"
    fun predictions(channelId: String) = "predictions-channel-v1.$channelId"
    fun hypeTrain(channelId: String) = "hype-train-events-v1.$channelId"

    /** The same messages under the name Twitch's website listens to since 2026; both were delivered on 2026-12-26. */
    fun hypeTrainV2(channelId: String) = "hype-train-events-v2.$channelId"
    fun pins(channelId: String) = "pinned-chat-updates-v1.$channelId"
    fun redemptions(channelId: String) = "community-points-channel-v1.$channelId"

    /** The stream's title and category as the streamer changes them (`broadcast_settings_update`). */
    fun streamInfo(channelId: String) = "broadcast-settings-update.$channelId"

    /** The streamer's goals: followers, subs, ... */
    fun goals(channelId: String) = "creator-goals-events-v1.$channelId"

    /** The viewer's own points (earned, bonus chest ready). Needs the authenticated socket (anonymous: SUB007). */
    fun userPoints(userId: String) = "community-points-user-v1.$userId"

    /** Every channel topic a viewer reads; all of them were accepted anonymously when tried on 2026-11-25. */
    fun channel(channelId: String) = listOf(polls(channelId), predictions(channelId), hypeTrain(channelId), hypeTrainV2(channelId), pins(channelId), redemptions(channelId))
}

/** A hype train as the banner shows it. [level] starts at 1; [progress] of [goal] is within the level. */
data class HypeTrain(
    val id: String,
    val channelId: String,
    val level: Int,
    val progress: Long,
    val goal: Long,
    val total: Long,
    /** When the train runs out without more contributions (epoch ms), or null. */
    val expiresAtMillis: Long?,
    /** Set once it is over: "COMPLETED", "EXPIRED", ... */
    val endReason: String? = null,
    /** Its kind, conductors and rewards, once asked for (live messages don't have them). */
    val details: TrainDetails? = null,
) {
    val ended: Boolean get() = endReason != null
}

/** A message pinned in chat, for every viewer. */
data class PinnedChat(
    val id: String,
    val channelId: String,
    val messageId: String,
    val senderId: String,
    val senderLogin: String,
    val senderName: String,
    val senderColor: String,
    val text: String,
    val pinnedBy: String,
    /** Epoch ms; null = until unpinned. */
    val endsAtMillis: Long?,
    /** "MOD" for a moderator's pin, "PAID" for a Hype Chat. */
    val type: String = "MOD",
)

/** Something live happened in a channel (or to the viewer's points); parsed from a Hermes message. */
sealed interface LiveEvent {
    data class PollChanged(val channelId: String, val poll: Poll) : LiveEvent
    data class PredictionChanged(val channelId: String, val prediction: Prediction) : LiveEvent
    data class HypeTrainChanged(val train: HypeTrain) : LiveEvent

    /** A hype train is about to start in [channelId], or ([train] null) no longer. */
    data class HypeTrainApproaching(val channelId: String, val train: ApproachingTrain?) : LiveEvent
    data class Pinned(val pin: PinnedChat) : LiveEvent
    data class PinTimingChanged(val channelId: String, val pinId: String, val endsAtMillis: Long?) : LiveEvent
    data class Unpinned(val channelId: String, val pinId: String) : LiveEvent

    /**
     * A channel point reward was redeemed; [inputRequired] ones also arrive as chat messages with a reward ID.
     * [powerUp]: one of Twitch's own power-ups (highlight, Gigantify, message effect, ...) or one bought with Bits,
     * not a channel point reward; [kind], [bits] and [emote] then say which, as in StreamEvent.RedemptionAdded.
     */
    data class Redeemed(
        val channelId: String,
        val redemption: Redemption,
        val inputRequired: Boolean,
        val powerUp: Boolean = false,
        /** The reward's state as the message has it (cooldown, stock, pause), when it says. */
        val rewardState: RewardState? = null,
        val kind: String? = null,
        val bits: Long? = null,
        val emote: String? = null,
    ) : LiveEvent

    /** A viewer gave points to one of the channel's community goals (its title is the [redemption]'s reward). */
    data class GoalContribution(val channelId: String, val redemption: Redemption) : LiveEvent

    /** The streamer changed one of [channelId]'s rewards, or it rested, sold out or came back (`custom-reward-updated`). */
    data class RewardUpdated(val channelId: String, val state: RewardState) : LiveEvent

    /** A reward was [added] to the channel, or removed. */
    data class RewardListed(val channelId: String, val added: Boolean, val rewardId: String, val title: String, val cost: Long) : LiveEvent

    /**
     * A community goal (viewers give points to it) is new ([step] "created"), changed ("updated", also with every gift) or
     * removed ("deleted"). [status]: UNSTARTED, STARTED, ENDED or FULFILLED; [given] of [points] so far.
     */
    data class CommunityGoalChanged(
        val channelId: String, val id: String, val step: String, val title: String, val status: String, val points: Long, val given: Long,
    ) : LiveEvent

    /** The streamer changed the stream's title or category; the old ones as Twitch says them. */
    data class StreamInfoChanged(
        val channelId: String, val title: String, val category: String, val oldTitle: String?, val oldCategory: String?,
    ) : LiveEvent

    /** A creator goal, [type] e.g. FOLLOWERS or NEW_SUBS; [step]: "created", "updated", "achieved" or "finished". */
    data class GoalChanged(
        val channelId: String, val id: String, val step: String, val type: String, val description: String, val current: Long, val target: Long,
    ) : LiveEvent

    /** Around a hype train: one is about to start, [userName] gives the most ([source]: SUBS or BITS), one may start again. */
    data class HypeTrainNews(val channelId: String, val kind: Kind, val id: String = "", val userName: String = "", val source: String = "") : LiveEvent {
        enum class Kind { APPROACHING, CONDUCTOR, READY_AGAIN }
    }

    /** The viewer earned points in [channelId] ([reason] e.g. WATCH, CLAIM, WATCH_STREAK, RAID). */
    data class PointsEarned(val userId: String, val channelId: String, val amount: Long, val reason: String, val balance: Long?) : LiveEvent

    /** The viewer spent points in [channelId], in this app or anywhere else (a reward, a prediction, a goal): [balance] is left. */
    data class PointsSpent(val userId: String, val channelId: String, val balance: Long) : LiveEvent

    /** The viewer's bonus chest is ready in [channelId]: claim it with [claimId] (GQL ClaimCommunityPoints). */
    data class ClaimAvailable(val userId: String, val channelId: String, val claimId: String) : LiveEvent
}

/**
 * A custom reward's state as a Hermes message has it; null fields: the message didn't say. [cooldownKnown]: it had
 * `cooldown_expires_at`, so [cooldownEndsAtMs] is Twitch's word (null: not resting). [inStock] is false also when its
 * count this stream reached its limit per stream.
 */
data class RewardState(
    val rewardId: String,
    val cooldownKnown: Boolean = false,
    val cooldownEndsAtMs: Long? = null,
    /** Seconds it rests after each redemption, when the message says it has a cooldown. */
    val cooldownSeconds: Int? = null,
    val inStock: Boolean? = null,
    val paused: Boolean? = null,
    val enabled: Boolean? = null,
    val title: String? = null,
    val cost: Long? = null,
)

/**
 * Turns Hermes payloads into [LiveEvent]s. Shapes: predictions, redemptions and hype trains as received from Hermes
 * on 2026-11-25 (fixtures in the tests); polls, pins and the user points topic as documented by open-source clients
 * (OldTwitch's event notes, MiniTwitch's and twitch4j's PubSub models, lurkloot), since none of those happened while
 * we listened. Unknown types and malformed payloads give null.
 */
object LiveEventParser {
    fun parse(topic: String, type: String, payload: JsonObject): LiveEvent? = runCatching {
        val id = topic.substringAfter('.', "")
        val data = payload.obj("data")
        when {
            topic.startsWith("polls.") -> data?.obj("poll")?.let { poll(it) }?.let { LiveEvent.PollChanged(id, it) }
            topic.startsWith("predictions-channel-v1.") -> data?.obj("event")?.let { prediction(it) }?.let { LiveEvent.PredictionChanged(id, it) }
            topic.startsWith("hype-train-events-v1.") || topic.startsWith("hype-train-events-v2.") -> hypeTrainNews(type, id, data ?: JsonObject(emptyMap()))
                ?: data?.let { hypeTrain(type, id, it) }?.let { LiveEvent.HypeTrainChanged(it) }
            topic.startsWith("broadcast-settings-update.") -> streamInfo(id, payload)
            topic.startsWith("creator-goals-events-v1.") -> (data?.obj("goal") ?: data)?.let { goal(id, type, it) }
            topic.startsWith("pinned-chat-updates-v1.") -> data?.let { pin(type, id, it) }
            topic.startsWith("community-points-channel-v1.") -> when (type) {
                "reward-redeemed" -> data?.obj("redemption")?.let { redemption(id, it, automatic = false) }
                "automatic-reward-redeemed" -> (data?.obj("redemption") ?: data?.obj("automatic_reward_redemption"))?.let { redemption(id, it, automatic = true) }
                "custom-reward-updated" -> data?.obj("updated_reward")?.let { rewardState(it) }?.let { LiveEvent.RewardUpdated(it.first ?: id, it.second) }
                "custom-reward-created" -> (data?.obj("new_reward") ?: data?.obj("created_reward"))?.let { rewardListed(id, it, added = true) }
                "custom-reward-deleted" -> data?.obj("deleted_reward")?.let { rewardListed(id, it, added = false) }
                "community-goal-created", "community-goal-updated", "community-goal-deleted" ->
                    data?.obj("community_goal")?.let { communityGoal(id, type, it) }
                "community-goal-contribution" -> data?.obj("contribution")?.let { goalContribution(id, it, data.str("timestamp").orEmpty()) }
                // A name of its own for the channel's power-ups, should Twitch have one.
                else -> if (type.endsWith("-redeemed")) data?.obj("redemption")?.let { redemption(id, it, automatic = false, powerUp = true) } else null
            }
            topic.startsWith("community-points-user-v1.") -> data?.let { userPoints(type, id, it) }
            else -> null
        }
    }.getOrNull()

    // ---- Polls ---------------------------------------------------------------------------------------------------

    /** `POLL_CREATE` / `POLL_UPDATE` / `POLL_COMPLETE` / `POLL_TERMINATE` / `POLL_ARCHIVE`: all carry the whole poll. */
    fun poll(p: JsonObject): Poll? {
        val id = p.str("poll_id") ?: return null
        val choices = p.objects("choices").mapNotNull { o ->
            Poll.Choice(
                id = o.str("choice_id") ?: return@mapNotNull null,
                title = o.str("title").orEmpty(),
                votes = o.obj("votes")?.long("total")?.toInt() ?: 0,
                channelPointsVotes = o.obj("votes")?.long("channel_points")?.toInt() ?: 0,
            )
        }
        return Poll(
            id = id,
            title = p.str("title").orEmpty(),
            choices = choices,
            status = p.str("status").orEmpty().uppercase(),
            duration = p.long("duration_seconds")?.toInt() ?: 0,
            startedAt = p.str("started_at").orEmpty(),
            endedAt = p.str("ended_at"),
        )
    }

    // ---- Predictions -------------------------------------------------------------------------------------------

    /**
     * `event-created` / `event-updated`. Statuses: ACTIVE, LOCKED, RESOLVE_PENDING, RESOLVED, CANCEL_PENDING,
     * CANCELED (as Twitch sends them; the banner treats the *_PENDING ones as closed).
     */
    fun prediction(e: JsonObject): Prediction? {
        val id = e.str("id") ?: return null
        val outcomes = e.objects("outcomes").mapNotNull { x ->
            Prediction.Outcome(
                id = x.str("id") ?: return@mapNotNull null,
                title = x.str("title").orEmpty(),
                users = x.long("total_users")?.toInt() ?: 0,
                channelPoints = x.long("total_points") ?: 0,
                color = x.str("color").orEmpty(),
            )
        }
        return Prediction(
            id = id,
            title = e.str("title").orEmpty(),
            winningOutcomeId = e.str("winning_outcome_id"),
            outcomes = outcomes,
            predictionWindow = e.long("prediction_window_seconds")?.toInt() ?: 0,
            status = e.str("status").orEmpty().uppercase(),
            createdAt = e.str("created_at").orEmpty(),
            endedAt = e.str("ended_at"),
            lockedAt = e.str("locked_at"),
        )
    }

    // ---- Hype train --------------------------------------------------------------------------------------------

    private fun hypeTrain(type: String, channelId: String, d: JsonObject): HypeTrain? = when (type) {
        // Received: data.progress {level{value,goal}, value, goal, total}, expires_at.
        "hype-train-progression", "hype-train-level-up" -> {
            val progress = d.obj("progress") ?: return null
            HypeTrain(
                id = d.str("id").orEmpty(),
                channelId = channelId,
                level = progress.obj("level")?.long("value")?.toInt() ?: 1,
                progress = progress.long("value") ?: 0,
                goal = progress.long("goal") ?: progress.obj("level")?.long("goal") ?: 0,
                total = progress.long("total") ?: 0,
                expiresAtMillis = millis(d["expires_at"]) ?: millis(d["expiresAt"]),
            )
        }
        // Documented (OldTwitch): the GraphQL-style execution object.
        "hype-train-start" -> hypeTrainExecution(channelId, d)
        // Received: data.ending_reason, ended_at (ms).
        "hype-train-end" -> HypeTrain(
            id = d.str("id").orEmpty(),
            channelId = channelId,
            level = 0,
            progress = 0,
            goal = 0,
            total = 0,
            expiresAtMillis = null,
            endReason = d.str("ending_reason") ?: "ENDED",
        )
        else -> null
    }

    /** `hype-train-approaching` {approaching_hype_train_id}, `hype-train-conductor-update` {source, user{…}}, `hype-train-cooldown-expiration`. */
    private fun hypeTrainNews(type: String, channelId: String, d: JsonObject): LiveEvent.HypeTrainNews? = when (type) {
        "hype-train-approaching" ->
            LiveEvent.HypeTrainNews(channelId, LiveEvent.HypeTrainNews.Kind.APPROACHING, id = d.str("approaching_hype_train_id").orEmpty())
        "hype-train-conductor-update" -> d.obj("user")?.let { u ->
            val name = u.str("display_name")?.ifBlank { null } ?: u.str("login").orEmpty()
            if (name.isBlank()) null
            else LiveEvent.HypeTrainNews(channelId, LiveEvent.HypeTrainNews.Kind.CONDUCTOR, userName = name, source = d.str("source").orEmpty().uppercase())
        }
        "hype-train-cooldown-expiration" -> LiveEvent.HypeTrainNews(channelId, LiveEvent.HypeTrainNews.Kind.READY_AGAIN)
        else -> null
    }

    // ---- The stream's title and category, creator goals ----------------------------------------------------------

    /** `broadcast_settings_update` {status, old_status, game, old_game}, as open-source clients log it (no `data` around it). */
    private fun streamInfo(channelId: String, p: JsonObject): LiveEvent? {
        val title = p.str("status")
        val category = p.str("game")
        if (title == null && category == null) return null
        return LiveEvent.StreamInfoChanged(channelId, title.orEmpty(), category.orEmpty(), p.str("old_status"), p.str("old_game"))
    }

    /** `goal_created` / `goal_updated` / `goal_achieved` / `goal_finished`, as open-source clients log them. */
    private fun goal(channelId: String, type: String, g: JsonObject): LiveEvent? = LiveEvent.GoalChanged(
        channelId = channelId,
        id = g.str("id") ?: return null,
        step = type.removePrefix("goal_"),
        type = g.str("contributionType").orEmpty(),
        description = g.str("description").orEmpty(),
        current = g.long("currentContributions") ?: 0,
        target = g.long("targetContributions") ?: 0,
    )

    /** A running hype train as Twitch's GraphQL API writes it ([LiveStateGql]). */
    internal fun hypeTrainExecution(channelId: String, d: JsonObject): HypeTrain {
        val progress = d.obj("progress")
        return HypeTrain(
            id = d.str("id").orEmpty(),
            channelId = channelId,
            level = progress?.obj("level")?.long("value")?.toInt() ?: 1,
            progress = progress?.long("progression") ?: 0,
            goal = progress?.long("goal") ?: 0,
            total = progress?.long("total") ?: 0,
            expiresAtMillis = millis(d["expiresAt"]),
        )
    }

    // ---- Pins --------------------------------------------------------------------------------------------------

    private fun pin(type: String, channelId: String, d: JsonObject): LiveEvent? {
        val id = d.str("id") ?: return null
        return when (type) {
            "pin-message" -> {
                val m = d.obj("message") ?: return null
                val sender = m.obj("sender")
                LiveEvent.Pinned(
                    PinnedChat(
                        id = id,
                        channelId = channelId,
                        messageId = m.str("id") ?: id,
                        senderId = sender?.str("id") ?: sender?.str("user_id").orEmpty(),
                        senderLogin = sender?.str("login").orEmpty(),
                        senderName = sender?.str("display_name") ?: sender?.str("login").orEmpty(),
                        senderColor = sender?.str("chat_color").orEmpty(),
                        text = m.obj("content")?.str("text").orEmpty(),
                        pinnedBy = d.obj("pinned_by")?.str("display_name").orEmpty(),
                        endsAtMillis = millis(m["ends_at"]),
                        type = m.str("type") ?: "MOD",
                    ),
                )
            }
            "update-message" -> LiveEvent.PinTimingChanged(channelId, id, millis(d["ends_at"]))
            "unpin-message" -> LiveEvent.Unpinned(channelId, id)
            else -> null
        }
    }

    // ---- Redemptions -------------------------------------------------------------------------------------------

    /**
     * Automatic rewards as Chatterino reads them: `reward {reward_type, pricing_type, cost, bits_cost (often 0),
     * default_bits_cost}` and, for a celebration, its emote under `redemption_metadata`.
     */
    private fun redemption(channelId: String, r: JsonObject, automatic: Boolean, powerUp: Boolean = false): LiveEvent? {
        val reward = r.obj("reward") ?: return null
        val user = r.obj("user")
        val redeemedAt = r.str("redeemed_at").orEmpty()
        val id = r.str("id")?.ifEmpty { null } ?: user?.str("id")?.takeIf { redeemedAt.isNotEmpty() }?.let { "$it-$redeemedAt" } ?: return null
        val rewardType = ChannelPoints.powerUpType(reward.str("reward_type") ?: reward.str("type") ?: "")
        val saysBits = listOf("pricing_type", "cost_type", "currency").any { reward.str(it).equals("BITS", ignoreCase = true) }
        val bits = listOf("bits_cost", "bits", "default_bits_cost").firstNotNullOfOrNull { k -> reward.long(k)?.takeIf { it > 0 } }
        val pricedInBits = saysBits || (reward.long("bits_cost") ?: reward.long("bits") ?: 0) > 0 || rewardType in ChannelPoints.BITS_POWER_UP_TYPES
        // A points reward costs at least 1 point: one at 0 is a power-up, whatever else it says.
        @Suppress("NAME_SHADOWING")
        val powerUp = powerUp || automatic || pricedInBits || rewardType in ChannelPoints.POINTS_POWER_UP_TYPES || reward.long("cost") == 0L
        // Twitch's own ones are known by their type, the channel's by their title.
        val kind = if (!powerUp) null else rewardType.takeIf {
            it.isNotEmpty() && (automatic || it in ChannelPoints.BITS_POWER_UP_TYPES || it in ChannelPoints.POINTS_POWER_UP_TYPES)
        } ?: StreamEvent.RedemptionAdded.CUSTOM_POWER_UP
        val input = r.str("user_input").orEmpty()
        return LiveEvent.Redeemed(
            channelId = r.str("channel_id") ?: reward.str("channel_id") ?: channelId,
            redemption = Redemption(
                id = id,
                userId = user?.str("id").orEmpty(),
                userLogin = user?.str("login").orEmpty(),
                userName = user?.str("display_name").orEmpty(),
                userInput = input,
                status = r.str("status").orEmpty(),
                redeemedAt = redeemedAt,
                reward = Redemption.Reward(
                    id = reward.str("id").orEmpty(),
                    title = reward.str("title").orEmpty(),
                    prompt = reward.str("prompt").orEmpty(),
                    cost = if (pricedInBits) 0 else reward.long("cost") ?: reward.long("default_cost") ?: 0,
                ),
            ),
            inputRequired = reward.bool("is_user_input_required") == true || input.isNotBlank(),
            powerUp = powerUp,
            rewardState = if (powerUp) null else rewardState(reward)?.second,
            kind = kind,
            bits = bits.takeIf { powerUp && (pricedInBits || kind == StreamEvent.RedemptionAdded.CUSTOM_POWER_UP) },
            emote = r.obj("redemption_metadata")?.obj("celebration_emote_metadata")?.obj("emote")?.str("token")?.ifEmpty { null }
                ?: reward.obj("unlocked_emote")?.let { it.str("name") ?: it.str("token") }?.ifEmpty { null },
        )
    }

    private fun rewardListed(channelId: String, r: JsonObject, added: Boolean): LiveEvent? = LiveEvent.RewardListed(
        channelId, added, rewardId = r.str("id") ?: return null, title = r.str("title").orEmpty(), cost = r.long("cost") ?: 0,
    )

    /** `community_goal` {id, title, status, goal_amount, points_contributed}, as in twitch4j. */
    private fun communityGoal(channelId: String, type: String, g: JsonObject): LiveEvent? = LiveEvent.CommunityGoalChanged(
        channelId, id = g.str("id") ?: return null, step = type.removePrefix("community-goal-"), title = g.str("title").orEmpty(),
        status = g.str("status").orEmpty().uppercase(), points = g.long("goal_amount") ?: 0, given = g.long("points_contributed") ?: 0,
    )

    /** `community-goal-contribution`, as in twitch4j's CommunityGoalContribution; not seen live here yet. */
    private fun goalContribution(channelId: String, c: JsonObject, at: String): LiveEvent? {
        val goal = c.obj("goal")
        val user = c.obj("user") ?: return null
        val amount = c.long("amount")?.takeIf { it > 0 } ?: return null
        val goalId = goal?.str("id").orEmpty()
        return LiveEvent.GoalContribution(
            channelId = c.str("channel_id") ?: channelId,
            redemption = Redemption(
                // It has no ID: the viewer's running total tells one from the next (and repeats of one apart).
                id = c.str("id") ?: listOf("goal", goalId, user.str("id"), c.long("total_contribution") ?: at).joinToString("-"),
                userId = user.str("id").orEmpty(),
                userLogin = user.str("login").orEmpty(),
                userName = user.str("display_name").orEmpty(),
                redeemedAt = at,
                reward = Redemption.Reward(id = "goal:$goalId", title = goal?.str("title").orEmpty(), cost = amount),
            ),
        )
    }

    /**
     * A reward object (`custom-reward-updated`'s `updated_reward`, a redemption's `reward`): its channel ID (when it
     * says) and state. Shape as in twitch4j's `ChannelPointsReward` (PubSub).
     */
    fun rewardState(reward: JsonObject): Pair<String?, RewardState>? {
        val id = reward.str("id")?.takeIf { it.isNotEmpty() } ?: return null
        val cooldownKnown = reward.containsKey("cooldown_expires_at")
        val ends = if (cooldownKnown) millis(reward["cooldown_expires_at"]) else null
        val cooldown = reward.obj("global_cooldown")?.takeIf { it.bool("is_enabled") == true }?.long("global_cooldown_seconds")?.toInt()?.takeIf { it > 0 }
        val max = reward.obj("max_per_stream")?.takeIf { it.bool("is_enabled") == true }?.long("max_per_stream")?.takeIf { it > 0 }
        val count = reward.long("redemptions_redeemed_current_stream")
        val used = max != null && count != null && count >= max
        val inStock = reward.bool("is_in_stock")?.let { it && !used } ?: if (used) false else null
        return reward.str("channel_id") to RewardState(
            rewardId = id,
            cooldownKnown = cooldownKnown,
            cooldownEndsAtMs = ends,
            cooldownSeconds = cooldown,
            inStock = inStock,
            paused = reward.bool("is_paused"),
            enabled = reward.bool("is_enabled"),
            title = reward.str("title"),
            cost = reward.long("cost"),
        )
    }

    // ---- The viewer's own points -------------------------------------------------------------------------------

    /**
     * `points-earned` {channel_id, point_gain{total_points, reason_code}, balance{balance}}, `points-spent`
     * {balance{channel_id, balance}} (as TwitchChannelPointsMiner reads it), `claim-available` {claim{id, channel_id}}.
     */
    private fun userPoints(type: String, userId: String, d: JsonObject): LiveEvent? = when (type) {
        "points-earned" -> {
            val gain = d.obj("point_gain")
            val channel = gain?.str("channel_id") ?: d.str("channel_id")
            val amount = gain?.long("total_points")
            if (channel == null || amount == null) null
            else LiveEvent.PointsEarned(userId, channel, amount, gain.str("reason_code") ?: "UNKNOWN", d.obj("balance")?.long("balance"))
        }
        "points-spent" -> {
            val left = d.obj("balance")
            val channel = left?.str("channel_id") ?: d.str("channel_id")
            val balance = left?.long("balance")
            if (channel == null || balance == null) null else LiveEvent.PointsSpent(userId, channel, balance)
        }
        // The viewer's own redemptions in any channel (here, on Twitch's page, on another device).
        "reward-redeemed" -> d.obj("redemption")?.let { redemption(it.str("channel_id").orEmpty(), it, automatic = false) }
        "claim-available" -> {
            val claim = d.obj("claim")
            val claimId = claim?.str("id")
            val channel = claim?.str("channel_id")
            if (claimId.isNullOrEmpty() || channel.isNullOrEmpty()) null else LiveEvent.ClaimAvailable(userId, channel, claimId)
        }
        else -> null
    }

    // ---- Helpers -----------------------------------------------------------------------------------------------

    /** A timestamp as ISO text, epoch seconds or epoch ms; null when missing, zero or unreadable. */
    internal fun millis(value: Any?): Long? {
        val p = value as? JsonPrimitive ?: return null
        if (p.isString) return runCatching { Instant.parse(p.content).toEpochMilli() }.getOrNull()
        val n = p.doubleOrNull ?: return null
        if (n <= 0) return null
        return if (n > 100_000_000_000.0) n.toLong() else (n * 1000).toLong()
    }
}
