package app.ultraviolet.twitch.helix

import app.ultraviolet.twitch.TwitchJson
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import java.time.Instant
import java.util.Locale

// Stream-manager endpoints of the Twitch API, as extensions so this area doesn't edit HelixClient.kt.
// Shapes checked against https://dev.twitch.tv/docs/api/reference (Ads, Channels, Channel Points, Clips, Polls,
// Predictions, Raids, Search, Streams) on 2026-11-23. Every call here acts on the logged-in user's own channel:
// Twitch requires broadcaster_id to match the token's user for all of them.

// ---- Channel information ---------------------------------------------------------------------------------------

@Serializable
data class ChannelInfo(
    @SerialName("broadcaster_id") val broadcasterId: String,
    @SerialName("broadcaster_login") val broadcasterLogin: String = "",
    @SerialName("broadcaster_name") val broadcasterName: String = "",
    @SerialName("broadcaster_language") val language: String = "",
    @SerialName("game_id") val gameId: String = "",
    @SerialName("game_name") val gameName: String = "",
    val title: String = "",
    val delay: Int = 0,
    val tags: List<String> = emptyList(),
)

suspend fun HelixClient.getChannelInformation(broadcasterId: String): ChannelInfo? =
    get<HelixData<ChannelInfo>>("channels") { addQueryParameter("broadcaster_id", broadcasterId) }.data.firstOrNull()

/**
 * Changes the stream's title, category, tags and/or language. Null leaves a field unchanged; an empty [tags] list
 * removes all tags (Twitch: at most 10, each up to 25 characters without spaces). Twitch answers 204 No Content.
 */
suspend fun HelixClient.modifyChannelInformation(
    broadcasterId: String,
    title: String? = null,
    gameId: String? = null,
    tags: List<String>? = null,
    language: String? = null,
) {
    val body = buildJsonObject {
        title?.let { put("title", it) }
        gameId?.let { put("game_id", it) }
        language?.let { put("broadcaster_language", it) }
        tags?.let { list -> putJsonArray("tags") { list.forEach { add(it) } } }
    }
    sendRaw("PATCH", "channels", body.toBody()) { addQueryParameter("broadcaster_id", broadcasterId) }
}

@Serializable
data class Category(
    val id: String,
    val name: String,
    @SerialName("box_art_url") val boxArtUrl: String = "",
) {
    /** Box art at a given size; search results come at 52x72 with the size baked into the URL. */
    fun boxArt(width: Int, height: Int): String = sizedBoxArt(boxArtUrl, width, height)
}

/** A box-art URL (template or with a size baked in) at [width] x [height]. */
fun sizedBoxArt(url: String, width: Int, height: Int): String =
    url.replace("{width}", width.toString()).replace("{height}", height.toString())
        .replace(BOX_ART_SIZE, "-${width}x$height.")

private val BOX_ART_SIZE = Regex("""-\d+x\d+\.""")

suspend fun HelixClient.searchCategories(query: String, first: Int = 20): List<Category> =
    get<HelixPage<Category>>("search/categories") {
        addQueryParameter("query", query)
        addQueryParameter("first", first.toString())
    }.data

// ---- Markers & clips -------------------------------------------------------------------------------------------

@Serializable
data class StreamMarker(
    val id: String,
    @SerialName("created_at") val createdAt: String = "",
    @SerialName("position_seconds") val positionSeconds: Int = 0,
    val description: String = "",
)

/** Only works while live with VODs enabled (Twitch answers 404 otherwise). [description] is up to 140 characters. */
suspend fun HelixClient.createStreamMarker(userId: String, description: String? = null): StreamMarker {
    val body = buildJsonObject {
        put("user_id", userId)
        description?.takeIf { it.isNotBlank() }?.let { put("description", it.take(140)) }
    }
    return send<HelixData<StreamMarker>>("POST", "streams/markers", body.toBody()).data.first()
}

@Serializable
data class CreatedClip(val id: String, @SerialName("edit_url") val editUrl: String = "")

/**
 * Starts a clip of the last ~90 seconds; Twitch publishes the last [durationSeconds] (5–60, default 30) unless
 * edited at [CreatedClip.editUrl]. Clipping is asynchronous: the clip may still fail after this returns.
 */
suspend fun HelixClient.createClip(broadcasterId: String, title: String? = null, durationSeconds: Double? = null): CreatedClip =
    decodeData<CreatedClip>(
        sendRaw("POST", "clips", EMPTY_BODY.toBody()) {
            addQueryParameter("broadcaster_id", broadcasterId)
            title?.takeIf { it.isNotBlank() }?.let { addQueryParameter("title", it) }
            durationSeconds?.let { addQueryParameter("duration", String.format(Locale.ROOT, "%.1f", it.coerceIn(5.0, 60.0))) }
        },
    ).first()

@Serializable
data class Clip(
    val id: String,
    val url: String = "",
    val title: String = "",
    @SerialName("created_at") val createdAt: String = "",
    val duration: Double = 0.0,
    @SerialName("thumbnail_url") val thumbnailUrl: String = "",
    @SerialName("creator_name") val creatorName: String = "",
    @SerialName("broadcaster_name") val broadcasterName: String = "",
    @SerialName("view_count") val viewCount: Int = 0,
    /** The past broadcast it was clipped from; empty when there is none (none kept, or deleted). */
    @SerialName("video_id") val videoId: String = "",
)

/**
 * Clips by ID (up to 100). Twitch's advice after [createClip]: if the clip isn't listed here after about
 * 15 seconds, creating it failed.
 */
suspend fun HelixClient.getClips(ids: List<String>): List<Clip> =
    get<HelixPage<Clip>>("clips") { ids.take(100).forEach { addQueryParameter("id", it) } }.data

// ---- Polls -----------------------------------------------------------------------------------------------------

@Serializable
data class Poll(
    val id: String,
    val title: String = "",
    val choices: List<Choice> = emptyList(),
    @SerialName("channel_points_voting_enabled") val channelPointsVotingEnabled: Boolean = false,
    @SerialName("channel_points_per_vote") val channelPointsPerVote: Int = 0,
    /** ACTIVE, COMPLETED, TERMINATED, ARCHIVED, MODERATED or INVALID (EventSub's lowercase values are upper-cased). */
    val status: String = "",
    val duration: Int = 0,
    @SerialName("started_at") val startedAt: String = "",
    @SerialName("ended_at") val endedAt: String? = null,
) {
    @Serializable
    data class Choice(
        val id: String,
        val title: String = "",
        val votes: Int = 0,
        @SerialName("channel_points_votes") val channelPointsVotes: Int = 0,
    )

    val isActive: Boolean get() = status == "ACTIVE"
    val totalVotes: Int get() = choices.sumOf { it.votes }

    /** When the poll ends on its own, or null if [startedAt] can't be read. */
    val endsAt: Instant? get() = runCatching { Instant.parse(startedAt).plusSeconds(duration.toLong()) }.getOrNull()
}

suspend fun HelixClient.getPolls(broadcasterId: String, first: Int = 5): List<Poll> =
    get<HelixPage<Poll>>("polls") {
        addQueryParameter("broadcaster_id", broadcasterId)
        addQueryParameter("first", first.coerceIn(1, 20).toString())
    }.data

/**
 * Starts a poll (only one can run at a time). Twitch limits: title ≤ 60 characters, 2–5 choices of ≤ 25 characters,
 * 15–1800 seconds.
 */
suspend fun HelixClient.createPoll(
    broadcasterId: String,
    title: String,
    choices: List<String>,
    durationSeconds: Int,
    channelPointsPerVote: Int? = null,
): Poll {
    val body = buildJsonObject {
        put("broadcaster_id", broadcasterId)
        put("title", title)
        putJsonArray("choices") { choices.forEach { c -> addJsonObject { put("title", c) } } }
        put("duration", durationSeconds)
        if (channelPointsPerVote != null) {
            put("channel_points_voting_enabled", true)
            put("channel_points_per_vote", channelPointsPerVote)
        }
    }
    return send<HelixData<Poll>>("POST", "polls", body.toBody()).data.first()
}

/** Ends a running poll; [archive] also hides it from the channel (status ARCHIVED instead of TERMINATED). */
suspend fun HelixClient.endPoll(broadcasterId: String, pollId: String, archive: Boolean = false): Poll {
    val body = buildJsonObject {
        put("broadcaster_id", broadcasterId)
        put("id", pollId)
        put("status", if (archive) "ARCHIVED" else "TERMINATED")
    }
    return send<HelixData<Poll>>("PATCH", "polls", body.toBody()).data.first()
}

// ---- Predictions -----------------------------------------------------------------------------------------------

@Serializable
data class Prediction(
    val id: String,
    val title: String = "",
    @SerialName("winning_outcome_id") val winningOutcomeId: String? = null,
    val outcomes: List<Outcome> = emptyList(),
    @SerialName("prediction_window") val predictionWindow: Int = 0,
    /** ACTIVE, LOCKED, RESOLVED or CANCELED. */
    val status: String = "",
    @SerialName("created_at") val createdAt: String = "",
    @SerialName("ended_at") val endedAt: String? = null,
    @SerialName("locked_at") val lockedAt: String? = null,
) {
    @Serializable
    data class Outcome(
        val id: String,
        val title: String = "",
        val users: Int = 0,
        @SerialName("channel_points") val channelPoints: Long = 0,
        /** BLUE or PINK. */
        val color: String = "",
    )

    val isOpen: Boolean get() = status == "ACTIVE" || status == "LOCKED"

    /** When predictions close on their own, or null if [createdAt] can't be read. */
    val locksAt: Instant? get() = runCatching { Instant.parse(createdAt).plusSeconds(predictionWindow.toLong()) }.getOrNull()
}

/** How [endPrediction] ends a prediction. */
enum class PredictionEnd { LOCKED, RESOLVED, CANCELED }

suspend fun HelixClient.getPredictions(broadcasterId: String, first: Int = 5): List<Prediction> =
    get<HelixPage<Prediction>>("predictions") {
        addQueryParameter("broadcaster_id", broadcasterId)
        addQueryParameter("first", first.coerceIn(1, 25).toString())
    }.data

/** Starts a prediction. Twitch limits: title ≤ 45 characters, 2–10 outcomes of ≤ 25 characters, 1–1800 seconds. */
suspend fun HelixClient.createPrediction(
    broadcasterId: String,
    title: String,
    outcomes: List<String>,
    windowSeconds: Int,
): Prediction {
    val body = buildJsonObject {
        put("broadcaster_id", broadcasterId)
        put("title", title)
        putJsonArray("outcomes") { outcomes.forEach { o -> addJsonObject { put("title", o) } } }
        put("prediction_window", windowSeconds)
    }
    return send<HelixData<Prediction>>("POST", "predictions", body.toBody()).data.first()
}

/**
 * Locks, resolves or cancels (refunds) a prediction. [winningOutcomeId] is required for [PredictionEnd.RESOLVED].
 */
suspend fun HelixClient.endPrediction(
    broadcasterId: String,
    predictionId: String,
    end: PredictionEnd,
    winningOutcomeId: String? = null,
): Prediction {
    require(end != PredictionEnd.RESOLVED || winningOutcomeId != null) { "Resolving needs a winning outcome" }
    val body = buildJsonObject {
        put("broadcaster_id", broadcasterId)
        put("id", predictionId)
        put("status", end.name)
        if (end == PredictionEnd.RESOLVED) put("winning_outcome_id", winningOutcomeId)
    }
    return send<HelixData<Prediction>>("PATCH", "predictions", body.toBody()).data.first()
}

// ---- Ads -------------------------------------------------------------------------------------------------------

/** Times are Unix seconds; 0 means "none" (no ad scheduled, not live, no snooze refill pending...). */
@Serializable
data class AdSchedule(
    @SerialName("next_ad_at") val nextAdAt: Long = 0,
    @SerialName("last_ad_at") val lastAdAt: Long = 0,
    val duration: Int = 0,
    @SerialName("preroll_free_time") val prerollFreeTime: Int = 0,
    @SerialName("snooze_count") val snoozeCount: Int = 0,
    @SerialName("snooze_refresh_at") val snoozeRefreshAt: Long = 0,
)

suspend fun HelixClient.getAdSchedule(broadcasterId: String): AdSchedule? =
    get<HelixData<AdSchedule>>("channels/ads") { addQueryParameter("broadcaster_id", broadcasterId) }.data.firstOrNull()

/** Pushes the next automatic mid-roll back 5 minutes. 429 = no snoozes left (or another ad request is running). */
suspend fun HelixClient.snoozeNextAd(broadcasterId: String): AdSchedule =
    decodeData<AdSchedule>(
        sendRaw("POST", "channels/ads/schedule/snooze", EMPTY_BODY.toBody()) { addQueryParameter("broadcaster_id", broadcasterId) },
    ).first()

@Serializable
data class CommercialResult(val length: Int = 0, val message: String = "", @SerialName("retry_after") val retryAfter: Int = 0)

/** Runs an ad break now (partners/affiliates, live only). Twitch caps [lengthSeconds] at the channel's maximum. */
suspend fun HelixClient.startCommercial(broadcasterId: String, lengthSeconds: Int): CommercialResult {
    val body = buildJsonObject {
        put("broadcaster_id", broadcasterId)
        put("length", lengthSeconds)
    }
    return send<HelixData<CommercialResult>>("POST", "channels/commercial", body.toBody()).data.first()
}

// ---- Raids -----------------------------------------------------------------------------------------------------

@Serializable
data class RaidStarted(@SerialName("created_at") val createdAt: String = "")

/**
 * Starts a raid; Twitch shows a 90-second countdown (the broadcaster can press "Raid now" on twitch.tv). Whether
 * it happened is only known from the `channel.raid` EventSub event. Limit: 10 requests per 10 minutes.
 */
suspend fun HelixClient.startRaid(fromBroadcasterId: String, toBroadcasterId: String): RaidStarted =
    decodeData<RaidStarted>(
        sendRaw("POST", "raids", EMPTY_BODY.toBody()) {
            addQueryParameter("from_broadcaster_id", fromBroadcasterId)
            addQueryParameter("to_broadcaster_id", toBroadcasterId)
        },
    ).first()

suspend fun HelixClient.cancelRaid(broadcasterId: String) {
    sendRaw("DELETE", "raids", null) { addQueryParameter("broadcaster_id", broadcasterId) }
}

// ---- Channel points --------------------------------------------------------------------------------------------

@Serializable
data class CustomReward(
    val id: String,
    val title: String = "",
    val prompt: String = "",
    val cost: Long = 0,
    @SerialName("background_color") val backgroundColor: String = "",
    @SerialName("is_enabled") val isEnabled: Boolean = true,
    @SerialName("is_user_input_required") val isUserInputRequired: Boolean = false,
    @SerialName("is_paused") val isPaused: Boolean = false,
    @SerialName("is_in_stock") val isInStock: Boolean = true,
    @SerialName("should_redemptions_skip_request_queue") val skipQueue: Boolean = false,
    @SerialName("max_per_stream_setting") val maxPerStream: MaxPerStream = MaxPerStream(),
    @SerialName("max_per_user_per_stream_setting") val maxPerUserPerStream: MaxPerUserPerStream = MaxPerUserPerStream(),
    @SerialName("global_cooldown_setting") val globalCooldown: GlobalCooldown = GlobalCooldown(),
) {
    @Serializable
    data class MaxPerStream(@SerialName("is_enabled") val enabled: Boolean = false, @SerialName("max_per_stream") val value: Long = 0)

    @Serializable
    data class MaxPerUserPerStream(
        @SerialName("is_enabled") val enabled: Boolean = false,
        @SerialName("max_per_user_per_stream") val value: Long = 0,
    )

    @Serializable
    data class GlobalCooldown(
        @SerialName("is_enabled") val enabled: Boolean = false,
        @SerialName("global_cooldown_seconds") val seconds: Long = 0,
    )

    /** The editable settings of this reward, e.g. to copy a reward this app can't manage. */
    fun toDraft() = RewardDraft(
        title = title,
        cost = cost,
        prompt = prompt,
        isEnabled = isEnabled,
        userInputRequired = isUserInputRequired,
        backgroundColor = backgroundColor,
        skipQueue = skipQueue,
        maxPerStream = maxPerStream.value.takeIf { maxPerStream.enabled },
        maxPerUserPerStream = maxPerUserPerStream.value.takeIf { maxPerUserPerStream.enabled },
        cooldownSeconds = globalCooldown.seconds.takeIf { globalCooldown.enabled },
        isPaused = isPaused,
    )
}

/**
 * The settings of a custom reward for creating or updating it. Limits that are null are turned off. Twitch updates
 * each limit as a pair (on/off + value), so [toJson] always sends both halves.
 */
data class RewardDraft(
    val title: String,
    val cost: Long,
    val prompt: String = "",
    val isEnabled: Boolean = true,
    val userInputRequired: Boolean = false,
    val backgroundColor: String = "",
    val skipQueue: Boolean = false,
    val maxPerStream: Long? = null,
    val maxPerUserPerStream: Long? = null,
    val cooldownSeconds: Long? = null,
    val isPaused: Boolean = false,
) {
    fun toJson(forUpdate: Boolean): JsonObject = buildJsonObject {
        put("title", title)
        put("cost", cost)
        put("prompt", prompt) // always, so clearing the description in an edit clears it on Twitch too
        put("is_enabled", isEnabled)
        put("is_user_input_required", userInputRequired)
        if (backgroundColor.isNotBlank()) put("background_color", backgroundColor)
        put("should_redemptions_skip_request_queue", skipQueue)
        put("is_max_per_stream_enabled", maxPerStream != null)
        maxPerStream?.let { put("max_per_stream", it) }
        put("is_max_per_user_per_stream_enabled", maxPerUserPerStream != null)
        maxPerUserPerStream?.let { put("max_per_user_per_stream", it) }
        put("is_global_cooldown_enabled", cooldownSeconds != null)
        cooldownSeconds?.let { put("global_cooldown_seconds", it) }
        if (forUpdate) put("is_paused", isPaused)
    }
}

/**
 * The channel's custom rewards. With [onlyManageable], only those created with this app's Client ID: Twitch lets an
 * app update rewards and fulfil or refund redemptions only for rewards it created itself (403 otherwise). Rewards
 * made on twitch.tv can still be seen, and their redemptions arrive over EventSub, but this app can't change them.
 * Needs Affiliate or Partner (403 otherwise).
 */
suspend fun HelixClient.getCustomRewards(broadcasterId: String, onlyManageable: Boolean = false): List<CustomReward> =
    get<HelixData<CustomReward>>("channel_points/custom_rewards") {
        addQueryParameter("broadcaster_id", broadcasterId)
        if (onlyManageable) addQueryParameter("only_manageable_rewards", "true")
    }.data

suspend fun HelixClient.createCustomReward(broadcasterId: String, draft: RewardDraft): CustomReward =
    decodeData<CustomReward>(
        sendRaw("POST", "channel_points/custom_rewards", draft.toJson(forUpdate = false).toBody()) {
            addQueryParameter("broadcaster_id", broadcasterId)
        },
    ).first()

/** Only for rewards created by this app (403 otherwise). */
suspend fun HelixClient.updateCustomReward(broadcasterId: String, rewardId: String, draft: RewardDraft): CustomReward =
    decodeData<CustomReward>(
        sendRaw("PATCH", "channel_points/custom_rewards", draft.toJson(forUpdate = true).toBody()) {
            addQueryParameter("broadcaster_id", broadcasterId)
            addQueryParameter("id", rewardId)
        },
    ).first()

/** Only for rewards created by this app. Twitch marks the reward's open redemptions as fulfilled. */
suspend fun HelixClient.deleteCustomReward(broadcasterId: String, rewardId: String) {
    sendRaw("DELETE", "channel_points/custom_rewards", null) {
        addQueryParameter("broadcaster_id", broadcasterId)
        addQueryParameter("id", rewardId)
    }
}

@Serializable
data class Redemption(
    val id: String,
    @SerialName("user_id") val userId: String = "",
    @SerialName("user_login") val userLogin: String = "",
    @SerialName("user_name") val userName: String = "",
    @SerialName("user_input") val userInput: String = "",
    /** UNFULFILLED, FULFILLED or CANCELED (EventSub's lowercase values are upper-cased). */
    val status: String = "",
    @SerialName("redeemed_at") val redeemedAt: String = "",
    val reward: Reward = Reward(""),
) {
    @Serializable
    data class Reward(val id: String, val title: String = "", val prompt: String = "", val cost: Long = 0)
}

/** Open (UNFULFILLED) redemptions of one reward, oldest first. Only for rewards created by this app (403 otherwise). */
suspend fun HelixClient.getRedemptions(
    broadcasterId: String,
    rewardId: String,
    status: String = "UNFULFILLED",
    after: String? = null,
): HelixPage<Redemption> =
    get("channel_points/custom_rewards/redemptions") {
        addQueryParameter("broadcaster_id", broadcasterId)
        addQueryParameter("reward_id", rewardId)
        addQueryParameter("status", status)
        addQueryParameter("sort", "OLDEST")
        addQueryParameter("first", "50")
        after?.let { addQueryParameter("after", it) }
    }

/** Marks open redemptions FULFILLED, or CANCELED ([refund] = true, which gives the viewer their points back). */
suspend fun HelixClient.updateRedemptionStatus(
    broadcasterId: String,
    rewardId: String,
    redemptionIds: List<String>,
    refund: Boolean,
): List<Redemption> {
    require(redemptionIds.size in 1..50) { "1 to 50 redemptions at a time" }
    val body = buildJsonObject { put("status", if (refund) "CANCELED" else "FULFILLED") }
    return decodeData(
        sendRaw("PATCH", "channel_points/custom_rewards/redemptions", body.toBody()) {
            redemptionIds.forEach { addQueryParameter("id", it) }
            addQueryParameter("broadcaster_id", broadcasterId)
            addQueryParameter("reward_id", rewardId)
        },
    )
}

// ---- Plumbing --------------------------------------------------------------------------------------------------

/** Some POSTs take everything in the query string; OkHttp still needs a body for POST/PATCH. */
private val EMPTY_BODY = JsonObject(emptyMap())

/** `send` takes no query parameters; this decodes what `sendRaw` returned the way `send` would. */
private inline fun <reified T> decodeData(text: String): List<T> = TwitchJson.decodeFromString<HelixData<T>>(text).data
