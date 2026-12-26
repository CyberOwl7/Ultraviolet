package app.ultraviolet.twitch.publicapi

import app.ultraviolet.twitch.TwitchApiException
import app.ultraviolet.twitch.TwitchJson
import app.ultraviolet.twitch.extensions.BitsOffer
import app.ultraviolet.twitch.extensions.ExtensionBits
import app.ultraviolet.twitch.gql.IntegrityToken
import app.ultraviolet.twitch.gql.withIntegrity
import app.ultraviolet.twitch.gqlPersisted
import app.ultraviolet.twitch.gqlQuery
import app.ultraviolet.twitch.bool
import app.ultraviolet.twitch.long
import app.ultraviolet.twitch.obj
import app.ultraviolet.twitch.objects
import app.ultraviolet.twitch.parsing
import app.ultraviolet.twitch.playback.IntegrityGrab
import app.ultraviolet.twitch.playback.PlaybackResolver
import app.ultraviolet.twitch.postGql
import app.ultraviolet.twitch.randomHexId
import app.ultraviolet.twitch.str
import app.ultraviolet.twitch.text.CoreText
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import okhttp3.OkHttpClient

/** A viewer's channel points in one channel, and the channel's custom rewards (their names in chat, redeeming). */
data class ChannelPoints(
    val channelId: String,
    val balance: Long?,
    /** The bonus chest waiting to be claimed, or null. */
    val claimId: String?,
    val rewards: Map<String, Reward>,
    /** The channel's power-ups (highlight a message, unlock an emote, Gigantify, custom ones, ...). */
    val powerUps: List<PowerUp> = emptyList(),
    /**
     * Whether the channel pays a watch streak bonus: false when channel points are off or its earning settings list
     * no streak bonus (the streamer turned watch streaks off), null when Twitch didn't say.
     */
    val watchStreaks: Boolean? = null,
    /** The channel's sub emotes for the emote power-ups; null when Twitch's answer didn't have them. */
    val emoteVariants: List<EmoteVariant>? = null,
) {
    data class Reward(
        val id: String,
        val title: String,
        val cost: Long,
        val color: String,
        /** As Twitch has it (null when the reward has none): sent back unchanged when redeeming. */
        val prompt: String? = null,
        val imageUrl: String? = null,
        val enabled: Boolean = true,
        val paused: Boolean = false,
        /** False once its limit per stream is used up. */
        val inStock: Boolean = true,
        val subOnly: Boolean = false,
        /** Redeeming it needs a text (it then shows up in chat as the viewer's message). */
        val inputRequired: Boolean = false,
        /** Until when it rests after the last redemption (epoch ms), or null. */
        val cooldownEndsAtMs: Long? = null,
        /** Seconds it rests after each redemption, or null when it has no cooldown. */
        val cooldownSeconds: Int? = null,
        /** Its limit per stream (everyone together), or null. */
        val maxPerStream: Int? = null,
        /** Its limit per viewer and stream, or null. */
        val maxPerUserPerStream: Int? = null,
        /** How often it was redeemed this stream (everyone together), when Twitch says. */
        val redeemedThisStream: Int? = null,
    ) {
        /**
         * Out of stock because its limit per stream is used up (as opposed to resting: Twitch also says "not in
         * stock" while a reward's cooldown runs). Null: Twitch's answer doesn't tell which.
         */
        val limitUsed: Boolean? get() = if (maxPerStream == null) false else redeemedThisStream?.let { it >= maxPerStream }

        /** Whether Twitch would take a redemption of it now, as far as this app can tell. */
        fun available(nowMs: Long): Boolean = enabled && !paused && inStock && (cooldownEndsAtMs == null || cooldownEndsAtMs <= nowMs)

        /**
         * A cooldown or a limit per stream: those count per stream, so Twitch most likely takes it only while the
         * channel is live (STREAM_NOT_LIVE otherwise). Rewards without them can be redeemed offline too.
         */
        val needsLive: Boolean get() = cooldownSeconds != null || cooldownEndsAtMs != null || maxPerStream != null || maxPerUserPerStream != null
    }

    /**
     * A power-up in this channel: one of Twitch's own rewards (`automaticRewards`, e.g. SEND_HIGHLIGHTED_MESSAGE) or
     * a channel's custom power-up. [bitsPriced] ones (Gigantify an emote, message effects, on-screen celebrations,
     * custom power-ups) cost Bits, not points: [cost] is then 0 and [bits] their price when Twitch says it.
     */
    data class PowerUp(
        /** Twitch's type, or "CUSTOM:<reward ID>" for a custom power-up (unique in a channel either way). */
        val type: String,
        /** Its price in points (0 for [bitsPriced] ones). */
        val cost: Long,
        val color: String,
        val imageUrl: String? = null,
        val enabled: Boolean = true,
        val bitsPriced: Boolean = false,
        /** Its price in Bits, or null when not [bitsPriced] or Twitch didn't say. */
        val bits: Long? = null,
        /** A custom power-up's own name (Twitch's own ones are named after [type]). */
        val title: String? = null,
    ) {
        /** A custom power-up's reward ID, else null. */
        val customId: String? get() = type.takeIf { it.startsWith(CUSTOM) }?.removePrefix(CUSTOM)
    }

    companion object {
        private const val CUSTOM = "CUSTOM:"

        /** Twitch's own power-ups bought with Bits (Twitch pays them out as automatic rewards for 0 points). */
        val BITS_POWER_UP_TYPES = setOf("MESSAGE_EFFECT", "GIGANTIFY_AN_EMOTE", "CELEBRATION", "ON_SCREEN_CELEBRATION")

        /** Twitch's own power-ups bought with points. */
        val POINTS_POWER_UP_TYPES = setOf(
            "SEND_HIGHLIGHTED_MESSAGE", "SINGLE_MESSAGE_BYPASS_SUB_MODE", "RANDOM_SUB_EMOTE_UNLOCK",
            "CHOSEN_SUB_EMOTE_UNLOCK", "CHOSEN_MODIFIED_SUB_EMOTE_UNLOCK",
        )

        /** Power-ups sent with a chat message, which shows them: the others only show as a line of their own. */
        val MESSAGE_POWER_UP_TYPES = setOf(
            "SEND_HIGHLIGHTED_MESSAGE", "SINGLE_MESSAGE_BYPASS_SUB_MODE", "MESSAGE_EFFECT", "GIGANTIFY_AN_EMOTE",
        )

        /**
         * [type] under the name used here: Twitch's website connections call two of them SEND_ANIMATED_MESSAGE and
         * SEND_GIGANTIFIED_EMOTE, EventSub writes all of them in lower case.
         */
        fun powerUpType(type: String): String = when (val t = type.uppercase()) {
            "SEND_ANIMATED_MESSAGE" -> "MESSAGE_EFFECT"
            "SEND_GIGANTIFIED_EMOTE" -> "GIGANTIFY_AN_EMOTE"
            else -> t
        }
    }
}

/**
 * The viewer's watch streak in a channel as Twitch has it (website GQL `RewardList`); [count] 0: no streak (none yet,
 * or broken). [milestoneId] and [shareStatus]: the milestone, for sharing it in chat ([ViewerGql.shareStreak]).
 */
data class WatchStreakInfo(val count: Int, val state: String?, val milestoneId: String? = null, val shareStatus: String? = null) {
    /** Twitch offers to share it now ("SHAREABLE"; "CAN_SHARE" in another tool's notes). */
    val shareable: Boolean get() = count > 0 && milestoneId != null && shareStatus in SHAREABLE

    private companion object {
        val SHAREABLE = setOf("SHAREABLE", "CAN_SHARE")
    }
}

sealed interface ShareResult {
    data object Shared : ShareResult
    /** Twitch took the share but not the message with it (the app sends that as a chat message). */
    data object SharedWithoutMessage : ShareResult
    data object IntegrityRequired : ShareResult
    data class Failed(val reason: String) : ShareResult
}

/**
 * A sub emote of the channel as the emote power-ups offer it ("Choose an Emote to Unlock", "Modify a Single Emote"):
 * [unlockable] when points can unlock it, with its modified versions (e.g. id "123_BW", modifier "MOD_BW").
 */
data class EmoteVariant(val id: String, val token: String, val unlockable: Boolean, val modifications: List<Modification>) {
    data class Modification(val id: String, val modifierId: String, val token: String)
}

sealed interface RedeemResult {
    data object Redeemed : RedeemResult
    /** An emote power-up went through: the emote now usable ([token] null when Twitch didn't say which). */
    data class Unlocked(val emoteId: String, val token: String?) : RedeemResult
    /** Twitch wants a Client-Integrity token (only its own apps can make one): redeem on its page instead. */
    data object IntegrityRequired : RedeemResult
    /** Twitch said no, with its reason ([code], e.g. NOT_ENOUGH_POINTS, STREAM_NOT_LIVE, MAX_PER_STREAM). */
    data class Refused(val code: String) : RedeemResult
    data class Failed(val reason: String) : RedeemResult
}

sealed interface ClaimResult {
    data object Claimed : ClaimResult
    /** Twitch wants a Client-Integrity token, which only its own website and apps can produce. */
    data object IntegrityRequired : ClaimResult
    data class Failed(val reason: String) : ClaimResult
}

/**
 * The few viewer features Twitch's official API doesn't offer, from its internal GraphQL endpoint (as the website
 * uses it): channel points (balance, the bonus chest and claiming it) with the user's twitch.tv *web* login, and
 * how long someone has followed a channel (the website's viewer card shows it to everyone; Helix only tells
 * moderators). Not an official API: Twitch can change or refuse it at any time, so it is all in this file and every
 * call fails softly. The web token is only ever sent to gql.twitch.tv.
 *
 * Channel points use Twitch's persisted query hashes for `ChannelPointsContext` and `ClaimCommunityPoints` (the ones
 * open-source channel point tools use); if Twitch retires them the calls fail with "PersistedQueryNotFound".
 */
class ViewerGql(
    private val http: OkHttpClient,
    private val webToken: () -> String?,
    private val gqlUrl: String = "https://gql.twitch.tv/gql",
    private val clientId: String = PlaybackResolver.WEB_PLAYER_CLIENT_ID,
    /** Opt-in test: a `Client-Integrity` token copied from Twitch's page, sent with the claim and redeem mutations. */
    private val integrity: () -> IntegrityToken? = { null },
    /** Automatic integrity tokens from Twitch's page for the claim and redeem mutations ([withIntegrity]). */
    private val integrityGrab: IntegrityGrab? = null,
) {
    val hasLogin: Boolean get() = webToken() != null

    /** The viewer's points in [channelLogin]; null without a web login. Throws [TwitchApiException] when refused. */
    suspend fun channelPoints(channelLogin: String): ChannelPoints? {
        val token = webToken() ?: return null
        val data = persisted("ChannelPointsContext", CHANNEL_POINTS_HASH, token) { put("channelLogin", channelLogin.lowercase()) }
        return parseChannelPoints(data)
    }

    /** Claims the bonus chest [claimId] in [channelId]. */
    suspend fun claim(channelId: String, claimId: String): ClaimResult =
        mutate(ClaimResult.IntegrityRequired, ClaimResult::Failed) { token, integrityToken ->
            val data = persisted("ClaimCommunityPoints", CLAIM_HASH, token, integrityToken) {
                putJsonObject("input") {
                    put("channelID", channelId)
                    put("claimID", claimId)
                }
            }
            val error = data.obj("claimCommunityPoints")?.obj("error")?.str("code")
            when {
                error == null -> ClaimResult.Claimed
                isIntegrity(error) -> ClaimResult.IntegrityRequired
                else -> ClaimResult.Failed(error)
            }
        }

    /**
     * Redeems [reward] in [channelId] for the viewer, with [text] for rewards that need one. Twitch checks the cost,
     * title and prompt against the reward as it is now (PROPERTIES_MISMATCH when it changed meanwhile). The request
     * is the website's `RedeemCustomReward` mutation (its shape confirmed against Twitch's schema).
     */
    suspend fun redeem(channelId: String, reward: ChannelPoints.Reward, text: String?, transactionId: String = newTransactionId()): RedeemResult =
        mutate(RedeemResult.IntegrityRequired, RedeemResult::Failed) { token, integrityToken ->
            val data = query(REDEEM_MUTATION, token, integrityToken) {
                putJsonObject("input") {
                    put("channelID", channelId)
                    put("cost", reward.cost)
                    put("prompt", reward.prompt)
                    put("rewardID", reward.id)
                    put("title", reward.title)
                    put("transactionID", transactionId)
                    if (!text.isNullOrBlank()) put("textInput", text.trim())
                }
            }
            parseRedeem(data)
        }

    /**
     * The channel's sub emotes for the emote power-ups, when [ChannelPoints.emoteVariants] didn't come with the
     * points: the same fields, in a query of their own. Null without a web login or when Twitch doesn't say.
     */
    suspend fun emoteVariants(channelLogin: String): List<EmoteVariant>? {
        val token = webToken() ?: return null
        return parseEmoteVariants(query(EMOTE_VARIANTS_QUERY, token) { put("login", channelLogin.lowercase()) })
    }

    /**
     * Uses one of Twitch's own points power-ups ([ChannelPoints.POINTS_POWER_UP_TYPES]) in [channelId]: [text] is the
     * message of a highlighted or sub-only-mode one, [emoteId] the emote to unlock (a modified one's own id, e.g.
     * "123_BW"). The website's mutations (persisted hashes and shapes from another open-source Twitch client), each
     * with a written-out query for when Twitch retires a hash. A repeat of the same [transactionId] isn't charged twice.
     */
    suspend fun redeemPowerUp(
        channelId: String,
        powerUp: ChannelPoints.PowerUp,
        text: String?,
        emoteId: String?,
        transactionId: String = newTransactionId(),
    ): RedeemResult = mutate(RedeemResult.IntegrityRequired, RedeemResult::Failed) { token, integrityToken ->
        val op = POWER_UP_OPS[powerUp.type.uppercase()] ?: return@mutate RedeemResult.Failed("Not supported here: ${powerUp.type}")
        if (op.input == PowerUpInput.Message && text.isNullOrBlank()) return@mutate RedeemResult.Failed("No message")
        if (op.input == PowerUpInput.Emote && emoteId.isNullOrBlank()) return@mutate RedeemResult.Failed("No emote")
        val variables: JsonObjectBuilder.() -> Unit = {
            putJsonObject("input") {
                put("channelID", channelId)
                put("cost", powerUp.cost)
                put("transactionID", transactionId)
                if (op.input == PowerUpInput.Message) put("message", text!!.trim())
                if (op.input == PowerUpInput.Emote) put("emoteID", emoteId)
            }
        }
        val data = if (op.hash == null) {
            query(op.query, token, integrityToken, variables)
        } else try {
            persisted(op.operation, op.hash, token, integrityToken, variables = variables)
        } catch (e: TwitchApiException) {
            if (!e.message.orEmpty().contains("PersistedQueryNotFound", ignoreCase = true)) throw e
            query(op.query, token, integrityToken, variables)
        }
        parsePowerUp(data, op.field, emoteId.takeIf { op.input == PowerUpInput.Emote })
    }

    /** The viewer's Bits to spend; null without a web login or when Twitch doesn't say. Throws when refused. */
    suspend fun bitsBalance(): Long? {
        val token = webToken() ?: return null
        val data = query(BITS_QUERY, token) {}
        return parseBitsBalance(data)
    }

    /**
     * Cheers [bits] Bits in [channelId] with [message] (the cheermote goes in front: [BitsSpend.cheerContent]). The web
     * chat box's own mutation; Twitch's AutoMod check stays on. The same [id] again isn't charged twice.
     */
    suspend fun sendCheer(channelId: String, bits: Int, message: String, id: String = newTransactionId()): BitsResult =
        spendBits(BitsSpend.CHEER_MUTATION, BitsSpend::parseCheer) {
            putJsonObject("input") {
                put("id", id)
                put("targetID", channelId)
                put("bits", bits)
                put("content", BitsSpend.cheerContent(bits, message))
                put("isAutoModEnabled", true)
                put("shouldCheerAnyway", false)
            }
        }

    /** Gigantify an emote (a Bits power-up): [emoteId] (written [emoteToken]) at the end of [message], for [bitsCost]. */
    suspend fun gigantifyEmote(
        channelId: String,
        bitsCost: Long,
        emoteId: String,
        emoteToken: String,
        message: String,
        transactionId: String = newTransactionId(),
    ): BitsResult = spendBits(BitsSpend.GIGANTIFY_MUTATION, BitsSpend::parseGigantify) {
        putJsonObject("input") {
            put("channelID", channelId)
            put("bitsCost", bitsCost)
            put("emoteID", emoteId)
            put("message", BitsSpend.gigantifyContent(message, emoteToken))
            put("transactionID", transactionId)
        }
    }

    /**
     * What [sku] costs in an extension, before anything is spent: the offer to confirm with [useBitsInExtension], or null when
     * Twitch makes none (it isn't sold here, not enough Bits, no login).
     */
    suspend fun offerInExtension(channelId: String, extensionClientId: String, sku: String): BitsOffer? =
        ifTaken(ExtensionBits.BEGIN_MUTATION, ExtensionBits::parseOffer) {
            put("channelID", channelId)
            put("extensionClientID", extensionClientId)
            put("sku", sku)
        }

    /** Spends the Bits of the offer [transactionId]. */
    suspend fun useBitsInExtension(transactionId: String): BitsResult = spendBits(
        ExtensionBits.END_MUTATION,
        { data -> data.obj("endUseBitsInExtension")?.let { BitsResult.Sent(it.long("balance")) } ?: BitsResult.Failed(CoreText.NO_ANSWER()) },
    ) { putJsonObject("input") { put("transactionID", transactionId) } }

    /** Tells an extension's maker who the viewer is ([show]), or no longer: its new tokens, or null when Twitch refused. */
    suspend fun linkExtension(channelId: String, extensionClientId: String, extensionToken: String, show: Boolean): Pair<String, String>? =
        ifTaken(ExtensionBits.LINK_MUTATION, ExtensionBits::parseLink) {
            put("channelID", channelId)
            put("extensionID", extensionClientId)
            put("jwt", extensionToken)
            put("showUser", show)
        }

    private data class Answer<T>(val value: T?, val integrityRequired: Boolean = false)

    /** What Twitch answers to [mutation], or null when it refused, whatever the reason. */
    private suspend fun <T> ifTaken(mutation: String, parse: (JsonObject) -> T?, input: JsonObjectBuilder.() -> Unit): T? =
        mutate(Answer(null, integrityRequired = true), { Answer(null) }) { token, integrityToken ->
            Answer(parse(query(mutation, token, integrityToken) { putJsonObject("input", input) }))
        }.value

    private suspend fun spendBits(mutation: String, parse: (JsonObject) -> BitsResult, variables: JsonObjectBuilder.() -> Unit): BitsResult =
        mutate(BitsResult.IntegrityRequired, BitsResult::Failed) { token, integrityToken -> parse(query(mutation, token, integrityToken, variables)) }

    /**
     * The viewer's current watch streak in [channelId], from the website's `RewardList` query (persisted hash, its
     * shape taken from an open-source channel points tool, not checked live): count 0 for no streak (see
     * [parseWatchStreak]); null without a web login or when the answer says nothing about the viewer.
     * [includeSuspended]: also a streak Twitch suspended (a missed stream, still savable); without it such a streak
     * reads as 0, so the two answers together tell an intact streak, a savable one and a lost one apart.
     */
    suspend fun watchStreak(channelId: String, includeSuspended: Boolean = false): WatchStreakInfo? {
        val token = webToken() ?: return null
        val data = persisted("RewardList", REWARD_LIST_HASH, token) {
            put("channelID", channelId)
            put("shouldIncludeAllSuspendedStreaks", includeSuspended)
        }
        return parseWatchStreak(data)
    }

    /**
     * The count to keep of the plain answer [active]: where that has no streak, the one Twitch suspended after a missed
     * stream, since a 0 stands for a streak that is gone. Null: Twitch didn't say.
     */
    suspend fun streakCount(channelId: String, active: WatchStreakInfo?): Int? = when {
        active == null -> null
        active.count > 0 -> active.count
        else -> watchStreak(channelId, includeSuspended = true)?.count
    }

    /**
     * Shares the watch streak milestone [milestoneId] in [channelId]'s chat (a notice under the viewer's name, as
     * the website's share button), with [message] if given, shown in the notice as on the website. The website's
     * `shareViewerMilestone` mutation; its input takes the message as `messageBody` (from another open-source Twitch
     * client's schema; `message` was refused, so the share went out without it and the app sent the text on its own).
     * Should Twitch refuse the message anyway, the share is sent without it ([ShareResult.SharedWithoutMessage]).
     */
    suspend fun shareStreak(channelId: String, milestoneId: String, message: String?): ShareResult {
        val text = message?.trim()?.takeIf { it.isNotEmpty() }
        val first = share(channelId, milestoneId, text)
        if (text == null || first !is ShareResult.Failed || !rejectsMessage(first.reason)) return first
        val again = share(channelId, milestoneId, null)
        return if (again == ShareResult.Shared) ShareResult.SharedWithoutMessage else again
    }

    private suspend fun share(channelId: String, milestoneId: String, message: String?): ShareResult =
        mutate(ShareResult.IntegrityRequired, ShareResult::Failed) { token, integrityToken ->
            val data = query(SHARE_MILESTONE_MUTATION, token, integrityToken) {
                putJsonObject("input") {
                    put("channelID", channelId)
                    put("milestoneID", milestoneId)
                    if (message != null) put("messageBody", message)
                }
            }
            val result = data.obj("shareViewerMilestone")
            val error = result?.obj("error")?.str("code")
            when {
                error != null && isIntegrity(error) -> ShareResult.IntegrityRequired
                error != null -> ShareResult.Failed(error)
                result?.obj("milestone") == null -> ShareResult.Failed(CoreText.SHARE_NOT_CONFIRMED())
                else -> ShareResult.Shared
            }
        }

    /** What the viewer has going in [channelId] ([ViewerPart]); null without a web login. Throws when refused. */
    suspend fun viewerPart(channelId: String): ViewerPart? {
        val token = webToken() ?: return null
        return TakePart.parse(query(TakePart.QUERY, token) { put("id", channelId) })
    }

    /** Puts [points] on [outcomeId] of the prediction [eventId]; more later adds to it. A repeated [id] isn't charged twice. */
    suspend fun predict(eventId: String, outcomeId: String, points: Long, id: String): TakePartResult =
        takePart(TakePart.PREDICT_MUTATION, { TakePart.parseAnswer(it, "makePrediction") }) {
            put("eventID", eventId)
            put("outcomeID", outcomeId)
            put("points", points)
            put("transactionID", id)
        }

    /** The viewer's ([userId]) vote for [choiceId] in [pollId]: the free one, or another one for [points]. */
    suspend fun voteInPoll(pollId: String, choiceId: String, userId: String, points: Long, id: String): TakePartResult =
        takePart(TakePart.VOTE_MUTATION, { TakePart.parseAnswer(it, "voteInPoll") }) {
            put("pollID", pollId)
            put("choiceID", choiceId)
            put("userID", userId)
            put("voteID", id)
            putJsonObject("tokens") {
                put("bits", 0)
                put("channelPoints", points)
            }
        }

    /** Gives [points] to [channelId]'s community goal [goalId]. */
    suspend fun giveToGoal(channelId: String, goalId: String, points: Long, id: String): TakePartResult =
        takePart(TakePart.GOAL_MUTATION, { TakePart.parseAnswer(it, "contributeCommunityPointsCommunityGoal") }) {
            put("channelID", channelId)
            put("goalID", goalId)
            put("amount", points)
            put("transactionID", id)
        }

    /** Announces the viewer's resubscription ([ResubOffer.token]) in [channelLogin]'s chat, [withStreak] with its months in a row. */
    suspend fun shareResub(channelLogin: String, token: String, message: String, withStreak: Boolean): TakePartResult =
        takePart(TakePart.RESUB_MUTATION, TakePart::parseResub) {
            put("channelLogin", channelLogin.lowercase())
            put("tokenID", token)
            put("includeStreak", withStreak)
            message.trim().takeIf { it.isNotEmpty() }?.let { put("message", it) }
        }

    /** Tells Twitch that the viewer goes along with the raid [raidId], so it counts them. Before the raid goes. */
    suspend fun joinRaid(raidId: String): TakePartResult =
        takePart(TakePart.JOIN_RAID_MUTATION, { TakePart.parseRaid(it, "joinRaid") }) { put("raidID", raidId) }

    /** Takes [joinRaid] back: the viewer stays behind after all. */
    suspend fun leaveRaid(raidId: String): TakePartResult =
        takePart(TakePart.LEAVE_RAID_MUTATION, { TakePart.parseRaid(it, "leaveRaid") }) { put("raidID", raidId) }

    private suspend fun takePart(mutation: String, parse: (JsonObject) -> TakePartResult, input: JsonObjectBuilder.() -> Unit): TakePartResult =
        mutate(TakePartResult.IntegrityRequired, TakePartResult::Failed) { token, integrityToken ->
            parse(query(mutation, token, integrityToken) { putJsonObject("input", input) })
        }

    /** [userId] is live now, or when their last broadcast started (ISO-8601; null: never, or Twitch didn't say). */
    data class LastLive(val liveNow: Boolean, val startedAt: String?)

    /**
     * Whether [userId] is live, and when they last went live (`lastBroadcast`, as the website's "Last live" on an
     * offline channel page); null if Twitch has no such user. Anonymous; throws when Twitch refuses.
     */
    suspend fun lastLive(userId: String): LastLive? {
        val data = query(LAST_LIVE_QUERY, token = null) { put("userID", userId) }
        val user = data.obj("user") ?: return null
        return LastLive(liveNow = user.obj("stream") != null, startedAt = user.obj("lastBroadcast")?.str("startedAt"))
    }

    /**
     * [userId]'s messages and moderation record in [channelId], which the viewer moderates, a page from [after]; null
     * without a web login. Throws when Twitch refuses.
     */
    suspend fun modUserLogs(channelId: String, userId: String, after: String? = null): ModUserLogs? {
        val token = webToken() ?: return null
        return ModUserLogs.parse(query(ModUserLogs.QUERY, token) {
            put("channelID", channelId)
            put("targetID", userId)
            after?.let { put("after", it) }
        })
    }

    /** A channel's running or last stream: its [id] (as Helix has it) and when it started (ISO-8601). */
    data class LastStream(val id: String, val startedAt: String)

    /**
     * The last stream of each of [userIds] (`lastBroadcast`), also when the channel keeps no past broadcasts; channels
     * that never streamed are left out. A hundred to a request. Anonymous; throws when Twitch refuses.
     */
    suspend fun lastStreams(userIds: List<String>): Map<String, LastStream> = userIds.chunked(100).flatMap { ids ->
        val data = query(LAST_STREAMS_QUERY, token = null) { putJsonArray("ids") { ids.forEach { add(JsonPrimitive(it)) } } }
        if (data["users"] !is JsonArray) throw TwitchApiException(200, "Unexpected answer from Twitch")
        data.objects("users").mapNotNull { u ->
            val last = u.obj("lastBroadcast")
            val id = last?.str("id")
            val started = last?.str("startedAt")
            if (id.isNullOrEmpty() || started.isNullOrEmpty()) null else (u.str("id") ?: return@mapNotNull null) to LastStream(id, started)
        }
    }.toMap()

    /** When [userId] followed [channelId] (ISO-8601), or null if they don't. Anonymous; throws when Twitch refuses. */
    suspend fun followedAt(userId: String, channelId: String): String? {
        val data = query(FOLLOW_QUERY, token = null) {
            put("userID", userId)
            put("channelID", channelId)
        }
        return data.obj("user")?.obj("follow")?.str("followedAt")
    }

    /**
     * [login]'s channel page as the website has it ([ChannelProfile]): with the twitch.tv login when there is one,
     * else without (all of it is public). Null when there's no such channel. Throws when Twitch refuses.
     */
    suspend fun channelProfile(login: String): ChannelProfile? =
        ChannelProfileGql.parse(query(ChannelProfileGql.QUERY, webToken()) { put("login", login.lowercase()) })

    /**
     * Live channels like [login], as twitch.tv's side bar suggests them on its page ("similar streamers", the
     * website's SideNav query, as Xtra's channel Suggestions tab reads it). Empty when Twitch has none to suggest.
     * Throws when Twitch refuses.
     */
    suspend fun channelSuggestions(login: String): List<ChannelProfile.Suggestion> {
        val token = webToken()
        // Twitch's recommendations answer with no shelves for a request without a device ID (Xtra sends one too).
        val data = persisted(ChannelProfileGql.SIDE_NAV, ChannelProfileGql.SIDE_NAV_HASH, token, headers = mapOf("X-Device-Id" to deviceId)) {
            put("creatorAnniversariesFeature", false)
            putJsonObject("input") {
                put("contextChannelName", login.lowercase())
                putJsonObject("recommendationContext") {
                    put("channelName", login.lowercase())
                    put("clientApp", "twilight")
                    put("location", "channel")
                    put("platform", "web")
                }
            }
            put("isLoggedIn", token != null)
            put("withFreeformTags", false)
        }
        return ChannelProfileGql.suggestions(data).filterNot { it.login.equals(login, ignoreCase = true) }
    }

    /**
     * Video [videoId]'s chat replay from [offsetSeconds] into it, or on from [cursor] (one of the two), as messages of
     * channel [channelId]. With the twitch.tv login when there is one. Throws when Twitch refuses (an integrity check
     * included); an empty page when it has nothing.
     */
    suspend fun videoComments(videoId: String, channelId: String, offsetSeconds: Int? = null, cursor: String? = null): ReplayPage =
        ChatReplayGql.parse(
            query(ChatReplayGql.QUERY, webToken()) {
                put("id", videoId)
                if (cursor != null) put("after", cursor) else put("offset", offsetSeconds ?: 0)
            },
            channelId,
        ) ?: ReplayPage(emptyList(), null, false)

    /** A video's (or, with [clip], a clip's by its slug) title, channel and counts; null when there's none. Throws when refused. */
    suspend fun videoDetails(id: String, clip: Boolean): VideoDetails? =
        VideoDetailsGql.parse(
            query(if (clip) VideoDetailsGql.CLIP_QUERY else VideoDetailsGql.VIDEO_QUERY, webToken()) { put(if (clip) "slug" else "id", id) },
            clip,
        )

    /** The viewer's chat identity, with their badges in [channelLogin]. Null without a web login. Throws when refused. */
    suspend fun chatIdentity(channelLogin: String): ChatIdentity? {
        val token = webToken() ?: return null
        return ChatIdentityGql.parse(query(ChatIdentityGql.QUERY, token) { put("channelLogin", channelLogin.lowercase()) })
    }

    /** The viewer's name colour as Twitch has it now ("#RRGGBB"); null when unknown. Throws when refused. */
    suspend fun chatColor(): String? {
        val token = webToken() ?: return null
        return ChatIdentityGql.color(query(ChatIdentityGql.COLOR_QUERY, token) {})
    }

    /** Makes [badge] the viewer's global badge; null shows none. */
    suspend fun selectGlobalBadge(badge: IdentityBadge?): IdentityResult =
        if (badge == null) {
            identityChange(ChatIdentityGql.DESELECT_GLOBAL, "deselectGlobalBadge") {}.first
        } else {
            identityChange(ChatIdentityGql.SELECT_GLOBAL, "selectGlobalBadge") {
                putJsonObject("input") {
                    put("badgeSetID", badge.setId)
                    put("badgeSetVersion", badge.version)
                }
            }.first
        }

    /** Uses [badge] in [channelId] instead of the global badge; null goes back to the global one there. */
    suspend fun selectChannelBadge(channelId: String, badge: IdentityBadge?): IdentityResult =
        if (badge == null) {
            identityChange(ChatIdentityGql.DESELECT_CHANNEL, "deselectChannelBadge") {
                putJsonObject("input") { put("channelID", channelId) }
            }.first
        } else {
            identityChange(ChatIdentityGql.SELECT_CHANNEL, "selectChannelBadge") {
                putJsonObject("input") {
                    put("badgeSetID", badge.setId)
                    put("badgeSetVersion", badge.version)
                    put("channelID", channelId)
                }
            }.first
        }

    /**
     * Asks for the name colour [color] (a [NamedChatColor.gqlName], or "#RRGGBB"). Twitch takes a colour it won't use
     * without an error (a custom one without Turbo or Prime), so the answer also has the colour it now has.
     */
    suspend fun updateChatColor(color: String): Pair<IdentityResult, String?> {
        val (result, data) = identityChange(ChatIdentityGql.UPDATE_COLOR, "updateChatColor") {
            putJsonObject("input") { put("color", color) }
        }
        return result to data?.let(ChatIdentityGql::color)
    }

    /** A chat identity mutation: done when Twitch answers its [field] without an error (and not "isSuccessful": false). */
    private suspend fun identityChange(
        mutation: String,
        field: String,
        variables: JsonObjectBuilder.() -> Unit,
    ): Pair<IdentityResult, JsonObject?> {
        var answer: JsonObject? = null
        val result = mutate(IdentityResult.IntegrityRequired, IdentityResult::Failed) { token, integrityToken ->
            val data = query(mutation, token, integrityToken, variables)
            val payload = data.obj(field)
            when {
                payload == null -> IdentityResult.Failed(CoreText.NO_ANSWER())
                payload.bool("isSuccessful") == false -> IdentityResult.Failed(CoreText.NOT_TAKEN())
                else -> {
                    answer = data
                    IdentityResult.Done
                }
            }
        }
        return result to answer
    }

    /**
     * Deletes [messageId] in [channelId] as the website's chat does, which lets moderators and the broadcaster delete
     * messages of their own (the official API's documentation says it doesn't). Null when it worked, else why not.
     */
    suspend fun deleteMessage(channelId: String, messageId: String): String? =
        mutate<String?>("Twitch asked for an integrity check", { it }) { token, integrityToken ->
            val data = query(DELETE_MESSAGE_MUTATION, token, integrityToken) {
                putJsonObject("input") {
                    put("channelID", channelId)
                    put("messageID", messageId)
                }
            }
            val code = data.obj("deleteChatMessage")?.str("responseCode") ?: CoreText.NO_ANSWER()
            code.takeIf { it != "SUCCESS" }
        }

    /**
     * Tells Twitch that [userId] (the web login's own ID) has watched the past broadcast [videoId] up to
     * [positionSeconds], as its player does while one plays: Twitch goes on there the next time, and it is how it knows
     * that the account watched it. Null when Twitch took it, else what went wrong.
     */
    suspend fun videoViewed(userId: String, videoId: String, positionSeconds: Int): String? =
        mutate<String?>("integrity check", { it }) { token, integrityToken ->
            val data = query(VIDEO_VIEWED_MUTATION, token, integrityToken) {
                putJsonObject("input") {
                    put("userID", userId)
                    put("videoID", videoId)
                    put("position", positionSeconds)
                    put("videoType", "VOD")
                }
            }
            if (data.obj("updateUserViewedVideo") == null) CoreText.NO_ANSWER() else null
        }

    /**
     * A mutation ([send]) with the web login, and with the integrity token when Twitch asks for one ([withIntegrity]).
     * What goes wrong comes back as [integrityRequired] or [failed], never thrown.
     */
    private suspend fun <R> mutate(
        integrityRequired: R,
        failed: (reason: String) -> R,
        send: suspend (token: String, integrityToken: IntegrityToken?) -> R,
    ): R {
        val token = webToken() ?: return failed("No twitch.tv login")
        return withIntegrity(integrity(), integrityGrab, refused = { it == integrityRequired }) { integrityToken ->
            try {
                send(token, integrityToken)
            } catch (e: TwitchApiException) {
                if (isIntegrity(e.message.orEmpty())) integrityRequired else failed(e.message.orEmpty())
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // No network, the data saver's cut, an answer that isn't JSON: a failure to show, never a crash.
                failed(e.javaClass.simpleName)
            }
        }
    }

    /** One device ID for this app run, for the requests that need one (recommendations). */
    private val deviceId = randomHexId()

    private suspend fun persisted(
        operation: String,
        hash: String,
        token: String?,
        integrityToken: IntegrityToken? = null,
        headers: Map<String, String> = emptyMap(),
        variables: JsonObjectBuilder.() -> Unit,
    ): JsonObject = post(gqlPersisted(operation, hash, variables), token, integrityToken, headers)

    private suspend fun query(query: String, token: String?, integrityToken: IntegrityToken? = null, variables: JsonObjectBuilder.() -> Unit): JsonObject =
        post(gqlQuery(query, variables = variables), token, integrityToken)

    /** Reads go without an integrity token: only the mutations Twitch guards with it get one. */
    private suspend fun post(
        body: JsonObject,
        token: String?,
        integrityToken: IntegrityToken? = null,
        headers: Map<String, String> = emptyMap(),
    ): JsonObject {
        val text = http.postGql(gqlUrl, integrityToken?.clientId ?: clientId, body, auth = token, headers = headers + integrityToken?.headers().orEmpty()) { _, t -> t.take(200) }
        return parsing { parseResponse(text) }
    }

    companion object {
        const val CHANNEL_POINTS_HASH = "1530a003a7d374b0380b79db0be0534f30ff46e61cffa2bc0e2468a909fbc024"
        const val CLAIM_HASH = "46aaeebe02c99afdf4fc97c7c0cba964124bf6b0af229395f1f6d1feed05b3d0"
        const val REWARD_LIST_HASH = "0b1471876d7647993731b9e3c6a13bf304c67fb31d07f06a945d42286ee377c4"

        private val VIDEO_VIEWED_MUTATION = """
            mutation VideoViewed(${'$'}input: UpdateUserViewedVideoInput!) {
              updateUserViewedVideo(input: ${'$'}input) { video { id } }
            }
        """.trimIndent()

        private const val BITS_QUERY = "query BitsBalance { currentUser { id bitsBalance } }"

        private val FOLLOW_QUERY = """
            query FollowAge(${'$'}userID: ID!, ${'$'}channelID: ID!) {
              user(id: ${'$'}userID) { follow(targetID: ${'$'}channelID) { followedAt } }
            }
        """.trimIndent()

        private val DELETE_MESSAGE_MUTATION = """
            mutation DeleteChatMessage(${'$'}input: DeleteChatMessageInput!) {
              deleteChatMessage(input: ${'$'}input) { responseCode }
            }
        """.trimIndent()

        private val LAST_LIVE_QUERY = """
            query LastLive(${'$'}userID: ID!) {
              user(id: ${'$'}userID) { stream { id } lastBroadcast { startedAt } }
            }
        """.trimIndent()

        private val LAST_STREAMS_QUERY = """
            query LastStreams(${'$'}ids: [ID!]) {
              users(ids: ${'$'}ids) { id lastBroadcast { id startedAt } }
            }
        """.trimIndent()

        private val REDEEM_MUTATION = """
            mutation RedeemCustomReward(${'$'}input: RedeemCommunityPointsCustomRewardInput!) {
              redeemCommunityPointsCustomReward(input: ${'$'}input) { error { code } redemption { id } }
            }
        """.trimIndent()

        private enum class PowerUpInput { None, Message, Emote }

        /** A points power-up's mutation: its persisted hash (if known), written-out query and answer field. */
        private class PowerUpOp(val operation: String, val hash: String?, val query: String, val field: String, val input: PowerUpInput)

        private fun mutation(name: String, inputType: String, field: String, answer: String) = """
            mutation $name(${'$'}input: $inputType!) {
              $field(input: ${'$'}input) { $answer }
            }
        """.trimIndent()

        private val POWER_UP_OPS = mapOf(
            "SEND_HIGHLIGHTED_MESSAGE" to PowerUpOp(
                "SendHighlightedChatMessage", "bb187d763156dc5c25c6457e1b32da6c5033cb7504854e6d33a8b876d10444b6",
                mutation("SendHighlightedChatMessage", "SendHighlightedChatMessageInput", "sendHighlightedChatMessage", "error { code }"),
                "sendHighlightedChatMessage", PowerUpInput.Message,
            ),
            "SINGLE_MESSAGE_BYPASS_SUB_MODE" to PowerUpOp(
                "SendSubsOnlyMessage", null,
                mutation("SendSubsOnlyMessage", "SendChatMessageThroughSubscriberModeInput", "sendChatMessageThroughSubscriberMode", "balance error { code }"),
                "sendChatMessageThroughSubscriberMode", PowerUpInput.Message,
            ),
            "RANDOM_SUB_EMOTE_UNLOCK" to PowerUpOp(
                "UnlockRandomSubscriberEmote", "f548e89966b21d0094f3dc35233232eb6ec76d63e02594c8a494407712a85350",
                mutation("UnlockRandomSubscriberEmote", "UnlockRandomSubscriberEmoteInput", "unlockRandomSubscriberEmote", "error { code }"),
                "unlockRandomSubscriberEmote", PowerUpInput.None,
            ),
            "CHOSEN_SUB_EMOTE_UNLOCK" to PowerUpOp(
                "UnlockChosenSubscriberEmote", null,
                mutation("UnlockChosenSubscriberEmote", "UnlockChosenSubscriberEmoteInput", "unlockChosenSubscriberEmote", "balance error { code }"),
                "unlockChosenSubscriberEmote", PowerUpInput.Emote,
            ),
            "CHOSEN_MODIFIED_SUB_EMOTE_UNLOCK" to PowerUpOp(
                "UnlockModifiedEmote", "30e8cc29b1d6d96809f5e35f5e7a550ae8bf5d26966a9637d919477ffd0bfc52",
                mutation("UnlockModifiedEmote", "UnlockChosenModifiedSubscriberEmoteInput", "unlockChosenModifiedSubscriberEmote", "balance error { code }"),
                "unlockChosenModifiedSubscriberEmote", PowerUpInput.Emote,
            ),
        )

        /** The hashes of [POWER_UP_OPS] (for the Twitch check, which tells changes from reads by them). */
        internal val POWER_UP_HASHES: Set<String> get() = POWER_UP_OPS.values.mapNotNullTo(HashSet()) { it.hash }

        /** Twitch's answer to a request it already took (same transaction): it went through. */
        private const val ALREADY_COMMITTED = "TRANSACTION_ALREADY_COMMITTED"

        /**
         * A power-up mutation's answer under [field]: no error is success; an emote one is [RedeemResult.Unlocked]
         * with [emoteId] (the chosen one) or, for a random one, the emote Twitch names if it does.
         */
        fun parsePowerUp(data: JsonObject, field: String, emoteId: String?): RedeemResult {
            val payload = data.obj(field) ?: return RedeemResult.Failed(CoreText.NO_ANSWER())
            val code = payload.obj("error")?.str("code")
            val won = (payload.obj("emote") ?: payload.obj("unlockedEmote"))?.let { e -> e.str("id")?.let { it to e.str("token") } }
            return when {
                code != null && code != ALREADY_COMMITTED -> if (isIntegrity(code)) RedeemResult.IntegrityRequired else RedeemResult.Refused(code)
                emoteId != null -> RedeemResult.Unlocked(emoteId, null)
                won != null -> RedeemResult.Unlocked(won.first, won.second)
                else -> RedeemResult.Redeemed
            }
        }

        /** `community.channel.communityPointsSettings.emoteVariants`; null when the answer has no such list. */
        fun parseEmoteVariants(data: JsonObject): List<EmoteVariant>? {
            val settings = data.obj("community")?.obj("channel")?.obj("communityPointsSettings")
            if (settings?.get("emoteVariants") !is JsonArray) return null
            return settings.objects("emoteVariants").mapNotNull { variant ->
                val emote = variant.obj("emote") ?: return@mapNotNull null
                val id = emote.str("id")?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
                EmoteVariant(
                    id = id,
                    token = emote.str("token") ?: id,
                    unlockable = variant.bool("isUnlockable") ?: false,
                    modifications = variant.objects("modifications").mapNotNull { mod ->
                        val modEmote = mod.obj("emote") ?: return@mapNotNull null
                        val modId = modEmote.str("id")?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
                        EmoteVariant.Modification(modId, mod.obj("modifier")?.str("id") ?: "", modEmote.str("token") ?: modId)
                    },
                )
            }
        }

        private val EMOTE_VARIANTS_QUERY = """
            query PowerUpEmotes(${'$'}login: String!) {
              community: user(login: ${'$'}login) {
                id
                channel {
                  id
                  communityPointsSettings {
                    emoteVariants { isUnlockable emote { id token } modifications { emote { id token } modifier { id } } }
                  }
                }
              }
            }
        """.trimIndent()

        /** 32 hex digits, like the website's: Twitch uses it to drop a repeated request. */
        fun newTransactionId(): String = randomHexId()

        fun parseRedeem(data: JsonObject): RedeemResult {
            val payload = data.obj("redeemCommunityPointsCustomReward") ?: return RedeemResult.Failed(CoreText.NO_ANSWER())
            val code = payload.obj("error")?.str("code")
            return when {
                code == null -> RedeemResult.Redeemed
                isIntegrity(code) -> RedeemResult.IntegrityRequired
                else -> RedeemResult.Refused(code)
            }
        }

        fun parseBitsBalance(data: JsonObject): Long? = data.obj("currentUser")?.long("bitsBalance")

        /**
         * `channel.self.watchStreakMilestone`: its `watchStreakMilestone.value` (a number, sent as a string). With the
         * viewer's `self` there but no streak in it (no milestone, no value, or 0), Twitch says there is none, which
         * is a count of 0 (a streak never started or broken), not "unknown": a broken streak's old number must go.
         * Null only when the answer says nothing about the viewer (no channel, no `self`) or the value isn't a number.
         */
        fun parseWatchStreak(data: JsonObject): WatchStreakInfo? {
            val self = data.obj("channel")?.obj("self") ?: return null
            val streak = self.obj("watchStreakMilestone") ?: return WatchStreakInfo(0, null)
            val milestone = streak.obj("watchStreakMilestone")
            val value = milestone?.str("value") ?: return WatchStreakInfo(0, streak.str("state"))
            val count = value.toIntOrNull()?.coerceAtLeast(0) ?: return null
            return WatchStreakInfo(count, streak.str("state"), milestone.str("id"), milestone.str("shareStatus"))
        }

        fun isIntegrity(text: String): Boolean = text.contains("integrity", ignoreCase = true)

        /** Twitch's GraphQL refusing the input's message field (`messageBody` in ShareViewerMilestoneInput). */
        fun rejectsMessage(reason: String): Boolean =
            reason.contains("message", ignoreCase = true) &&
                listOf("not defined", "unknown field", "invalid value", "is not a field").any { reason.contains(it, ignoreCase = true) }

        private val SHARE_MILESTONE_MUTATION = """
            mutation ShareViewerMilestone(${'$'}input: ShareViewerMilestoneInput!) {
              shareViewerMilestone(input: ${'$'}input) { milestone { id } error { code } }
            }
        """.trimIndent()

        /** `data` of a GQL answer; its first error as a [TwitchApiException] when there is no data. */
        fun parseResponse(text: String): JsonObject {
            val root = TwitchJson.parseToJsonElement(text).let { if (it is JsonArray) it.firstOrNull() else it } as? JsonObject
                ?: throw TwitchApiException(200, "Unexpected answer from Twitch")
            val data = root.obj("data")
            val error = root.objects("errors").firstOrNull()?.str("message")
            if (data == null || (error != null && data.values.all { it is JsonNull })) {
                throw TwitchApiException(200, error ?: "No data from Twitch")
            }
            return data
        }

        fun parseChannelPoints(data: JsonObject): ChannelPoints? {
            val community = data.obj("community") ?: return null
            val channel = community.obj("channel") ?: return null
            val points = channel.obj("self")?.obj("communityPoints")
            val settings = channel.obj("communityPointsSettings")
            val custom = settings?.objects("customRewards").orEmpty()
            // Custom power-ups (bought with Bits) come with the rewards: they are no points rewards. Twitch's answer
            // here may not say so, but a points reward costs at least 1 point, so one at 0 is a power-up.
            val (bitsCustom, pointsCustom) = custom.partition { it.bitsPrice() != null || it.saysBits() || it.firstLong("cost", "pointsCost") == 0L }
            val rewards = pointsCustom
                .mapNotNull { r ->
                    val id = r.str("id") ?: return@mapNotNull null
                    ChannelPoints.Reward(
                        id = id,
                        title = r.str("title") ?: "",
                        cost = r.firstLong("cost", "pointsCost", "defaultCost") ?: 0,
                        color = r.str("backgroundColor") ?: "",
                        prompt = r.str("prompt"),
                        imageUrl = r.image(),
                        enabled = r.bool("isEnabled") ?: true,
                        paused = r.bool("isPaused") ?: false,
                        inStock = r.bool("isInStock") ?: true,
                        subOnly = r.bool("isSubOnly") ?: false,
                        inputRequired = r.bool("isUserInputRequired") ?: false,
                        cooldownEndsAtMs = r.str("cooldownExpiresAt")?.let { runCatching { java.time.Instant.parse(it).toEpochMilli() }.getOrNull() },
                        cooldownSeconds = r.setting("globalCooldownSetting", "globalCooldownSeconds"),
                        maxPerStream = r.setting("maxPerStreamSetting", "maxPerStream"),
                        maxPerUserPerStream = r.setting("maxPerUserPerStreamSetting", "maxPerUserPerStream"),
                        redeemedThisStream = r.firstLong("redemptionsRedeemedCurrentStream")?.toInt(),
                    )
                }
            val automatic = settings?.objects("automaticRewards").orEmpty()
                .mapNotNull { r ->
                    val type = r.str("type")?.let(ChannelPoints::powerUpType) ?: return@mapNotNull null
                    // Unset (null) cost means the default one; Bits power-ups pay out for 0 points.
                    val points = r.firstLong("cost", "defaultCost") ?: 0
                    val bits = r.bitsPrice()
                    val bitsPriced = type in ChannelPoints.BITS_POWER_UP_TYPES || bits != null || r.saysBits() ||
                        (points <= 0 && type !in ChannelPoints.POINTS_POWER_UP_TYPES)
                    ChannelPoints.PowerUp(
                        type = type,
                        cost = if (bitsPriced) 0 else points,
                        color = r.str("backgroundColor") ?: r.str("defaultBackgroundColor") ?: "",
                        imageUrl = r.image(),
                        enabled = r.bool("isEnabled") ?: true,
                        bitsPriced = bitsPriced,
                        bits = bits,
                    )
                }
            val customPowerUps = bitsCustom.mapNotNull { r ->
                val id = r.str("id") ?: return@mapNotNull null
                ChannelPoints.PowerUp(
                    type = "CUSTOM:$id",
                    cost = 0,
                    color = r.str("backgroundColor") ?: "",
                    imageUrl = r.image(),
                    enabled = (r.bool("isEnabled") ?: true) && r.bool("isPaused") != true,
                    bitsPriced = true,
                    bits = r.bitsPrice(),
                    title = r.str("title"),
                )
            }
            val streakBonus = settings?.obj("earning")?.get("watchStreakPoints")
            val watchStreaks = when {
                settings?.bool("isEnabled") == false -> false
                // Off only when the list says so in numbers it can be read in; an unknown shape (or none) is unknown.
                streakBonus is JsonArray -> streakBonus.mapNotNull { (it as? JsonObject)?.firstLong("points") }
                    .takeIf { it.isNotEmpty() }?.any { it > 0 }
                else -> null
            }
            return ChannelPoints(
                channelId = channel.str("id") ?: community.str("id") ?: "",
                balance = points?.long("balance"),
                claimId = points?.obj("availableClaim")?.str("id"),
                rewards = rewards.associateBy { it.id },
                powerUps = automatic + customPowerUps,
                watchStreaks = watchStreaks,
                emoteVariants = parseEmoteVariants(data),
            )
        }

        /** The first of [keys] that holds a number (a key present as null counts as missing). */
        private fun JsonObject.firstLong(vararg keys: String): Long? = keys.firstNotNullOfOrNull { long(it) }

        /** A reward's picture: the streamer's, else Twitch's own. */
        private fun JsonObject.image(): String? = (obj("image") ?: obj("defaultImage"))?.let { it.str("url2x") ?: it.str("url") }

        /** A Bits price, under the names Twitch uses for it (Helix says `bits`), when above 0. */
        private fun JsonObject.bitsPrice(): Long? =
            (firstLong("bitsCost", "bits", "bitsAmount", "defaultBitsCost") ?: obj("pricing")?.takeIf { it.saysBits() }?.firstLong("amount", "cost"))
                ?.takeIf { it > 0 }

        /** Whether the reward says it is priced in Bits (`pricingType`/`costType`/`currency` BITS). */
        private fun JsonObject.saysBits(): Boolean =
            listOf("pricingType", "costType", "currency", "priceType").any { str(it)?.equals("BITS", ignoreCase = true) == true } ||
                bool("isBitsPowerUp") == true || bool("isPoweredByBits") == true || obj("pricing")?.let { p -> listOf("type", "currency").any { p.str(it)?.equals("BITS", true) == true } } == true

        /** A reward's `{ isEnabled, <value> }` setting: the value when it is on and above 0, else null. */
        private fun JsonObject.setting(key: String, value: String): Int? {
            val o = obj(key) ?: return null
            if (o.bool("isEnabled") != true) return null
            return o.long(value)?.toInt()?.takeIf { it > 0 }
        }
    }
}
