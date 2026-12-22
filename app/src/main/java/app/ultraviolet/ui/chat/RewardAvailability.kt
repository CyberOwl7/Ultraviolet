package app.ultraviolet.ui.chat

import app.ultraviolet.twitch.live.RewardState
import app.ultraviolet.twitch.publicapi.ChannelPoints
import kotlinx.serialization.Serializable

/**
 * Why a reward can't be redeemed right now, worked out before the viewer taps it: from Twitch's list (paused, sold out,
 * resting until a time), the viewer's balance, whether the channel is live, and what this app learned in this stream
 * ([StreamRedeems]: the viewer's own redemptions, and Twitch's refusals, which Twitch's list doesn't say for the
 * viewer alone, like their own limit per stream).
 */
sealed interface RewardBlock {
    /** Whether the row can still be tapped (a try that Twitch may take); the others are greyed out and do nothing. */
    val soft: Boolean get() = false

    data object Paused : RewardBlock
    data object SoldOut : RewardBlock
    /** The viewer used their own limit for this stream. */
    data object MyLimit : RewardBlock
    /** Resting until [untilMs] (a countdown); [exact] false: Twitch said it rests but not until when. */
    data class Resting(val untilMs: Long, val exact: Boolean) : RewardBlock
    data class NeedsPoints(val missing: Long) : RewardBlock
    /** Twitch refused it here as the channel is offline. */
    data object LiveOnly : RewardBlock
    /** Offline with a cooldown or limit: Twitch most likely wants the stream live, but it may still be tried. */
    data object ProbablyLiveOnly : RewardBlock {
        override val soft: Boolean get() = true
    }
}

/** [r]'s block now, or null when it can be redeemed. The order is how Twitch would say no: the hardest reason first. */
fun rewardBlock(
    r: ChannelPoints.Reward,
    balance: Long?,
    nowMs: Long,
    live: Boolean?,
    refusedOffline: Set<String>,
    seen: StreamRedeems,
): RewardBlock? {
    val held = seen.holds[r.id]?.takeIf { it.untilMs > nowMs }
    val twitchRests = r.cooldownEndsAtMs?.takeIf { it > nowMs }
    val mine = seen.count(r.id)
    val rest = when {
        twitchRests != null -> RewardBlock.Resting(twitchRests, exact = true)
        held?.kind == Hold.Kind.Resting -> RewardBlock.Resting(held.untilMs, exact = held.exact)
        else -> null
    }
    // Twitch says "not in stock" while a cooldown runs too: that is resting (with its countdown), unless its limit
    // per stream is known to be used up. Not in stock with a cooldown and no limit per stream can only be resting.
    val soldOut = held?.kind == Hold.Kind.SoldOut || r.limitUsed == true ||
        (!r.inStock && rest == null && !(r.cooldownSeconds != null && r.maxPerStream == null))
    return when {
        !r.enabled || r.paused || held?.kind == Hold.Kind.Unavailable -> RewardBlock.Paused
        soldOut -> RewardBlock.SoldOut
        held?.kind == Hold.Kind.MyLimit || r.maxPerUserPerStream.let { it != null && mine >= it } -> RewardBlock.MyLimit
        live == false && r.id in refusedOffline -> RewardBlock.LiveOnly
        rest != null -> rest
        !r.inStock -> RewardBlock.Resting(nowMs + (r.cooldownSeconds ?: 0) * 1_000L, exact = false)
        balance != null && balance < r.cost -> RewardBlock.NeedsPoints(r.cost - balance)
        live == false && r.needsLive -> RewardBlock.ProbablyLiveOnly
        else -> null
    }
}

/**
 * Something learned about a reward in this stream (at [sinceMs]), kept until [untilMs] (epoch ms; [Long.MAX_VALUE]:
 * the stream). Not [exact]: a guess from a refusal that didn't say until when (see [StreamRedeems.settled]).
 */
@Serializable
data class Hold(val kind: Kind, val untilMs: Long, val exact: Boolean = false, val sinceMs: Long = 0) {
    enum class Kind { Resting, SoldOut, MyLimit, Unavailable }
}

/**
 * What this app knows about the viewer's redemptions in one channel's current stream: how often they redeemed each
 * reward ([mine]) and what Twitch's refusals said ([holds]). A new stream ([streamId]) starts it afresh, as Twitch's
 * limits per stream do.
 */
@Serializable
data class StreamRedeems(
    val streamId: String? = null,
    val mine: Map<String, Int> = emptyMap(),
    val holds: Map<String, Hold> = emptyMap(),
    /** Reward ID -> IDs of the viewer's redemptions of it that Twitch's live events told of (any device). */
    val ids: Map<String, Set<String>> = emptyMap(),
) {
    /** How often the viewer redeemed reward [rewardId] in this stream, as far as this app knows. */
    fun count(rewardId: String): Int = maxOf(mine[rewardId] ?: 0, ids[rewardId]?.size ?: 0)

    /**
     * Twitch's live events tell of the viewer's redemption [redemptionId] of [rewardId] (in this app or anywhere
     * else): counted once, whichever way it was learned ([count] takes the larger of both counts).
     */
    fun told(rewardId: String, redemptionId: String): StreamRedeems {
        val known = ids[rewardId].orEmpty()
        return if (redemptionId.isEmpty() || redemptionId in known) this else copy(ids = ids + (rewardId to (known + redemptionId).toList().takeLast(MAX_IDS).toSet()))
    }

    /** The channel is live with [id]: a different stream than the one these were counted in starts over. */
    fun inStream(id: String): StreamRedeems = when (streamId) {
        id -> this
        null -> copy(streamId = id)
        else -> StreamRedeems(streamId = id)
    }

    /** The viewer redeemed [r] at [nowMs]: counted, and resting for its cooldown at once (before Twitch's list says so). */
    fun redeemed(r: ChannelPoints.Reward, nowMs: Long): StreamRedeems {
        val rest = r.cooldownSeconds?.let { Hold(Hold.Kind.Resting, nowMs + it * 1_000L, exact = true, sinceMs = nowMs) }
        return copy(
            mine = mine + (r.id to (mine[r.id] ?: 0) + 1),
            holds = if (rest != null) holds + (r.id to rest) else holds - r.id,
        )
    }

    /** Twitch refused [r] with [code] at [nowMs]: kept so the list shows it until it can be redeemed again. */
    fun refused(r: ChannelPoints.Reward, code: String, nowMs: Long): StreamRedeems {
        val hold = when (code.uppercase()) {
            "REWARD_MAX_PER_USER_PER_STREAM", "MAX_PER_USER_PER_STREAM" -> Hold(Hold.Kind.MyLimit, Long.MAX_VALUE, sinceMs = nowMs)
            "REWARD_MAX_PER_STREAM", "MAX_PER_STREAM", "NOT_IN_STOCK", "OUT_OF_STOCK" -> Hold(Hold.Kind.SoldOut, Long.MAX_VALUE, sinceMs = nowMs)
            // Twitch doesn't say until when: at most its cooldown, until Twitch's list (re-read) says better.
            "REWARD_GLOBAL_COOLDOWN", "GLOBAL_COOLDOWN", "COOLDOWN" ->
                Hold(Hold.Kind.Resting, nowMs + (r.cooldownSeconds?.times(1_000L) ?: UNKNOWN_REST_MS), sinceMs = nowMs)
            "REWARD_DISABLED", "REWARD_FORBIDDEN", "NOT_AVAILABLE", "DISABLED", "PAUSED", "FORBIDDEN" ->
                Hold(Hold.Kind.Unavailable, nowMs + UNKNOWN_REST_MS, sinceMs = nowMs)
            else -> return this
        }
        return copy(holds = holds + (r.id to hold))
    }

    /**
     * Twitch's list was read again at [nowMs]: guesses ([Hold.exact] false rests and "unavailable") at least
     * [SETTLE_MS] old give way to it (it has the true cooldown end and pause); ended holds go. "Sold out" goes once
     * [fresh] (the rewards just read; null when Twitch didn't answer) has the reward in stock and under its limit:
     * Twitch refuses as "not in stock" during a cooldown too, and a streamer can restock. The viewer's own limit
     * stays for the stream: Twitch's list doesn't say it.
     */
    fun settled(nowMs: Long, fresh: Map<String, ChannelPoints.Reward>? = null): StreamRedeems {
        val kept = holds.filter { (id, h) ->
            h.untilMs > nowMs && when {
                h.exact || h.kind == Hold.Kind.MyLimit || nowMs - h.sinceMs < SETTLE_MS -> true
                h.kind == Hold.Kind.SoldOut -> fresh?.get(id)?.let { it.inStock && it.limitUsed != true } != true
                else -> false
            }
        }
        return if (kept.size == holds.size) this else copy(holds = kept)
    }

    companion object {
        /** Not more redemption IDs per reward than this are kept (no limit per stream is that high in practice). */
        const val MAX_IDS = 200

        /** How long a refusal for a rest (or "unavailable") is believed when Twitch doesn't say until when. */
        const val UNKNOWN_REST_MS = 60_000L
        /** A guess this old yields to Twitch's list. */
        const val SETTLE_MS = 15_000L
    }
}

/**
 * [points] with reward [state] from a live event applied (null fields keep what was known). [redeemedAtMs]: the
 * event is a redemption at that time, so a reward with a cooldown rests from then on even when the message still has
 * the state from before it (Twitch sends `cooldown_expires_at` null with the redemption).
 */
fun applyRewardState(points: ChannelPoints?, state: RewardState, redeemedAtMs: Long?): ChannelPoints? {
    val p = points ?: return null
    val r = p.rewards[state.rewardId] ?: return p
    val cooldown = state.cooldownSeconds ?: r.cooldownSeconds
    val fromRedemption = if (redeemedAtMs != null && cooldown != null) redeemedAtMs + cooldown * 1_000L else null
    val told = if (state.cooldownKnown) state.cooldownEndsAtMs else r.cooldownEndsAtMs
    val ends = listOfNotNull(told, fromRedemption).maxOrNull()
    val next = r.copy(
        cooldownEndsAtMs = ends,
        inStock = state.inStock ?: r.inStock,
        paused = state.paused ?: r.paused,
        enabled = state.enabled ?: r.enabled,
    )
    return if (next == r) p else p.copy(rewards = p.rewards + (r.id to next))
}

/**
 * Twitch's list as just read ([fresh]) with what was known before ([old]) kept where the list is silent: a rest
 * that hasn't ended (a redemption seen live, the app's own) stays when the list has no `cooldownExpiresAt` for it,
 * so the countdown runs to its end instead of turning into "not in stock".
 */
fun keepKnownRests(old: ChannelPoints?, fresh: ChannelPoints, nowMs: Long): ChannelPoints {
    val before = old?.rewards ?: return fresh
    var changed = false
    val rewards = fresh.rewards.mapValues { (id, r) ->
        val known = before[id]?.cooldownEndsAtMs?.takeIf { it > nowMs }
        if (r.cooldownEndsAtMs == null && known != null && r.cooldownSeconds != null) {
            changed = true
            r.copy(cooldownEndsAtMs = known)
        } else r
    }
    return if (changed) fresh.copy(rewards = rewards) else fresh
}
