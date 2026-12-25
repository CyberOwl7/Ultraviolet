package app.ultraviolet.twitch.publicapi

import app.ultraviolet.twitch.bool
import app.ultraviolet.twitch.long
import app.ultraviolet.twitch.obj
import app.ultraviolet.twitch.objects
import app.ultraviolet.twitch.str
import app.ultraviolet.twitch.text.CoreText
import kotlinx.serialization.json.JsonObject

/** How taking part went: a prediction, a poll vote, points for a community goal, a shared resub, joining a raid. */
sealed interface TakePartResult {
    /** Twitch took it, now or before. */
    val wentThrough: Boolean get() = this == Done || this == AlreadyDone

    data object Done : TakePartResult
    /** Twitch has this very request already (its answer got lost): it went through before, and nothing was taken again. */
    data object AlreadyDone : TakePartResult
    /** Twitch wants a Client-Integrity token the app couldn't get: its own page can still do it. */
    data object IntegrityRequired : TakePartResult
    /** Twitch said no, with its reason ([code], e.g. EVENT_NOT_ACTIVE); [limit]: the most points it takes, if that's why. */
    data class Refused(val code: String, val limit: Long? = null) : TakePartResult
    /** No usable answer: it may or may not have gone through (sending the same ID again isn't charged twice). */
    data class Failed(val reason: String) : TakePartResult
}

/** What a signed-in viewer has going in one channel, and what they can still do there. */
data class ViewerPart(
    val balance: Long? = null,
    /** The poll running now, as it concerns the viewer. */
    val poll: ViewerPoll? = null,
    /** Prediction ID -> the viewer's points in it (running ones and the latest ones that ended). */
    val bets: Map<String, ViewerBet> = emptyMap(),
    /** Prediction ID -> why Twitch doesn't let the viewer take part (REGION_LOCKED, CAN_MANAGE_PREDICTIONS, ...). */
    val restrictions: Map<String, String> = emptyMap(),
    val resub: ResubOffer? = null,
    /** The channel's community goals taking points now. */
    val goals: List<CommunityGoal> = emptyList(),
)

/** [votes]: choice ID -> how many votes the viewer gave it. [extraVoteCost]: points for each vote after the free one, null when there are none. */
data class ViewerPoll(val id: String, val votes: Map<String, Int> = emptyMap(), val extraVoteCost: Long? = null) {
    val voted: Boolean get() = votes.values.any { it > 0 }
}

/** The viewer's [points] on [outcomeId]; [result] WIN, LOSE or REFUND once Twitch decided, with the points [won]. */
data class ViewerBet(val outcomeId: String, val points: Long, val result: String? = null, val won: Long? = null)

/** Twitch lets the viewer announce their resubscription in chat; [streakMonths] only shows when they choose so. */
data class ResubOffer(val id: String, val token: String, val months: Int, val streakMonths: Int)

/** A goal the channel's viewers give points to together. */
data class CommunityGoal(
    val id: String,
    val title: String,
    val description: String,
    val needed: Long,
    val given: Long,
    /** The most one viewer can give per stream (null: no limit known), and what this viewer gave in this one. */
    val perViewer: Long?,
    val givenByViewer: Long,
    val color: String,
    val imageUrl: String?,
) {
    /** The most points the viewer can give now with [balance] points. */
    fun most(balance: Long?): Long = listOfNotNull(needed - given, perViewer?.let { it - givenByViewer }, balance).min().coerceAtLeast(0)
}

/**
 * Taking part in what a channel runs, with the website's own requests: predictions, polls, community goals, raids and
 * sharing a resub (no official API has any of them for viewers). The requests and the read were checked against
 * Twitch's live schema on 2026-12-24 without a login, so none of them was ever carried out. Pure parts, for tests; the
 * calls are in [ViewerGql].
 */
object TakePart {
    /** The fewest points a prediction takes (as open-source channel points tools have it). */
    const val MIN_BET = 10L
    /** The most points one viewer can put on a prediction. */
    const val MAX_BET = 250_000L

    /** Error codes for [TakePartResult.AlreadyDone]. */
    private val ALREADY_DONE = setOf("DUPLICATE_TRANSACTION", "VOTE_ID_CONFLICT", "TRANSACTION_ALREADY_COMMITTED")

    /**
     * What [points] on [outcomePoints] of [total] pay when that outcome wins: the whole pot, shared by what each put in.
     * An estimate: later predictions change it.
     */
    fun payout(points: Long, outcomePoints: Long, total: Long): Long {
        if (points <= 0) return 0
        val outcome = outcomePoints.coerceAtLeast(0) + points
        return (points.toDouble() * (total.coerceAtLeast(0) + points) / outcome).toLong()
    }

    /** The answer of the mutation [field], which names its error in `error.code`. */
    fun parseAnswer(data: JsonObject, field: String): TakePartResult {
        val payload = data.obj(field) ?: return TakePartResult.Failed(CoreText.NO_ANSWER())
        val error = payload.obj("error")
        val code = error?.str("code")
        return when {
            error == null -> TakePartResult.Done
            code in ALREADY_DONE -> TakePartResult.AlreadyDone
            code == null -> TakePartResult.Failed("Twitch didn't say why")
            ViewerGql.isIntegrity(code) -> TakePartResult.IntegrityRequired
            else -> TakePartResult.Refused(code, error.long("maxPointsPerEvent")?.takeIf { code == "MAX_POINTS_PER_EVENT" })
        }
    }

    /** `useChatNotificationToken`'s answer: it only says whether it worked. */
    fun parseResub(data: JsonObject): TakePartResult =
        if (data.obj("useChatNotificationToken")?.bool("isSuccess") == true) TakePartResult.Done else TakePartResult.Failed(CoreText.NOT_TAKEN())

    /** The answer of `joinRaid` or `leaveRaid` ([field]): the raid's ID again. */
    fun parseRaid(data: JsonObject, field: String): TakePartResult =
        if (data.obj(field)?.str("raidID") != null) TakePartResult.Done else TakePartResult.Failed(CoreText.NO_ANSWER())

    fun parse(data: JsonObject): ViewerPart {
        val user = data.obj("user")
        val channel = data.obj("channel")
        val self = channel?.obj("self")
        val points = self?.obj("communityPoints")
        val running = channel?.objects("activePredictionEvents").orEmpty() + channel?.objects("lockedPredictionEvents").orEmpty()
        // What is running now last: it is the newer word on the same prediction.
        val bets = self?.objects("recentPredictions").orEmpty().mapNotNull { p -> bet(p)?.let { b -> p.obj("event")?.str("id")?.let { it to b } } } +
            running.mapNotNull { e -> e.obj("self")?.obj("prediction")?.let(::bet)?.let { b -> e.str("id")?.let { it to b } } }
        val given = points?.objects("goalContributions").orEmpty()
            .mapNotNull { g -> g.obj("goal")?.str("id")?.let { it to (g.long("userPointsContributedThisStream") ?: 0) } }.toMap()
        return ViewerPart(
            balance = points?.long("balance"),
            poll = user?.obj("viewablePoll")?.let(::poll),
            bets = bets.toMap(),
            restrictions = running.mapNotNull { e -> e.obj("self")?.str("restriction")?.let { r -> e.str("id")?.let { it to r } } }.toMap(),
            resub = user?.obj("self")?.obj("resubNotification")?.let(::resub),
            goals = channel?.obj("communityPointsSettings")?.objects("goals").orEmpty().mapNotNull { goal(it, given) },
        )
    }

    private fun poll(p: JsonObject): ViewerPoll? {
        val extra = p.obj("settings")?.obj("communityPointsVotes")
        return ViewerPoll(
            id = p.str("id") ?: return null,
            votes = p.obj("self")?.obj("voter")?.objects("choices").orEmpty().mapNotNull { c ->
                c.obj("pollChoice")?.str("id")?.let { it to (c.obj("votes")?.long("total")?.toInt() ?: 0) }
            }.toMap(),
            extraVoteCost = extra?.takeIf { it.bool("isEnabled") == true }?.long("cost")?.takeIf { it > 0 },
        )
    }

    private fun bet(p: JsonObject): ViewerBet? = ViewerBet(
        outcomeId = p.obj("outcome")?.str("id") ?: return null,
        points = p.long("points") ?: 0,
        result = p.str("result")?.uppercase(),
        won = p.long("pointsWon"),
    )

    private fun resub(r: JsonObject): ResubOffer? = ResubOffer(
        id = r.str("id") ?: return null,
        token = r.str("token") ?: return null,
        months = (r.long("cumulativeTenureMonths") ?: r.long("months") ?: 0).toInt(),
        streakMonths = (r.long("streakTenureMonths") ?: 0).toInt(),
    )

    /** A goal that takes points now; null for ones not started, reached or ended. */
    private fun goal(g: JsonObject, given: Map<String, Long>): CommunityGoal? {
        if (g.str("status")?.uppercase() != "STARTED" || g.bool("isInStock") == false) return null
        val id = g.str("id") ?: return null
        return CommunityGoal(
            id = id,
            title = g.str("title").orEmpty(),
            description = g.str("description").orEmpty(),
            needed = g.long("amountNeeded") ?: return null,
            given = g.long("pointsContributed") ?: 0,
            perViewer = g.long("perStreamUserMaximumContribution")?.takeIf { it > 0 },
            givenByViewer = given[id] ?: 0,
            color = g.str("backgroundColor").orEmpty(),
            imageUrl = (g.obj("image") ?: g.obj("defaultImage"))?.str("url2x"),
        )
    }

    internal val QUERY = """
        query ViewerPart(${'$'}id: ID!) {
          user(id: ${'$'}id) {
            id
            viewablePoll {
              id
              settings { communityPointsVotes { cost isEnabled } }
              self { voter { choices { pollChoice { id } votes { total } } } }
            }
            self { resubNotification { id token months cumulativeTenureMonths streakTenureMonths } }
          }
          channel(id: ${'$'}id) {
            id
            activePredictionEvents { ...Part }
            lockedPredictionEvents { ...Part }
            self {
              recentPredictions { id points pointsWon result outcome { id } event { id } }
              communityPoints { balance goalContributions { goal { id } userPointsContributedThisStream } }
            }
            communityPointsSettings {
              goals {
                id title description status isInStock amountNeeded pointsContributed perStreamUserMaximumContribution
                backgroundColor image { url2x } defaultImage { url2x }
              }
            }
          }
        }
        fragment Part on PredictionEvent { id self { restriction prediction { id points outcome { id } } } }
    """.trimIndent()

    internal val PREDICT_MUTATION = """
        mutation MakePrediction(${'$'}input: MakePredictionInput!) {
          makePrediction(input: ${'$'}input) { error { code maxPointsPerEvent } prediction { id } }
        }
    """.trimIndent()

    internal val VOTE_MUTATION = """
        mutation VoteInPoll(${'$'}input: VoteInPollInput!) {
          voteInPoll(input: ${'$'}input) { error { code } voter { id } }
        }
    """.trimIndent()

    internal val GOAL_MUTATION = """
        mutation ContributeCommunityPointsCommunityGoal(${'$'}input: ContributeCommunityPointsCommunityGoalInput!) {
          contributeCommunityPointsCommunityGoal(input: ${'$'}input) { error { code } }
        }
    """.trimIndent()

    internal val RESUB_MUTATION = """
        mutation UseChatNotificationToken(${'$'}input: UseChatNotificationTokenInput!) {
          useChatNotificationToken(input: ${'$'}input) { isSuccess }
        }
    """.trimIndent()

    internal val JOIN_RAID_MUTATION = """
        mutation JoinRaid(${'$'}input: JoinRaidInput!) {
          joinRaid(input: ${'$'}input) { raidID }
        }
    """.trimIndent()

    internal val LEAVE_RAID_MUTATION = """
        mutation LeaveRaid(${'$'}input: LeaveRaidInput!) {
          leaveRaid(input: ${'$'}input) { raidID }
        }
    """.trimIndent()
}
