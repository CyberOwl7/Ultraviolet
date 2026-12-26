package app.ultraviolet.twitch.events

import app.ultraviolet.twitch.bool
import app.ultraviolet.twitch.int
import app.ultraviolet.twitch.long
import app.ultraviolet.twitch.obj
import app.ultraviolet.twitch.objects
import app.ultraviolet.twitch.str
import kotlinx.serialization.json.JsonObject

/**
 * Keeps a [ChannelNow] current with the website's live messages ([app.ultraviolet.twitch.live.HermesClient]). All of the
 * topics are taken signed out; goals and leaderboards were received on 2026-12-26, the gift sub event's messages are as
 * the website reads them.
 */
object ChannelNowUpdates {
    fun gifts(channelId: String) = "promo-train-events-v1.$channelId"
    fun sponsors(channelId: String) = "sponsorships-v1.$channelId"
    fun charity(channelId: String) = "charity-campaign-donation-events-v1.$channelId"

    /** [now] with a message applied; [Result.reread]: it told only that something changed (or not all of it). */
    data class Result(val now: ChannelNow, val reread: Boolean = false)

    fun apply(now: ChannelNow, topic: String, type: String, payload: JsonObject): Result {
        val data = payload.obj("data")
        return when (topic.substringBefore('.')) {
            "promo-train-events-v1" -> gifts(now, type, data)
            "creator-goals-events-v1" -> goals(now, type, data)
            "leaderboard-events-v1" -> leaderboard(now, topic, payload)
            "sponsorships-v1", "charity-campaign-donation-events-v1" -> Result(now, reread = true)
            else -> Result(now)
        }
    }

    /** `progress` {progress{level{value}, value, goal, total}, …} for every gift; `campaign_update` {optedOut}. */
    private fun gifts(now: ChannelNow, type: String, d: JsonObject?): Result {
        if (type == "campaign_update") return if (d?.bool("optedOut") == true) Result(now.copy(gifts = null)) else Result(now, reread = true)
        val p = d?.obj("progress") ?: return Result(now, reread = true)
        val known = now.gifts ?: return Result(now, reread = true)
        val total = p.long("total") ?: 0
        // Messages can overtake each other: the total only grows.
        if (total < known.total) return Result(now)
        val filling = p.obj("level")?.int("value") ?: return Result(now, reread = true)
        val gifts = known.copy(filling = filling, goal = p.long("goal") ?: known.goal, progress = p.long("value") ?: known.progress, total = total)
        // Who gives the most isn't in it: worth asking when a level is done.
        return Result(now.copy(gifts = gifts), reread = filling != known.filling)
    }

    /** `goal_created`, `goal_updated`, `goal_achieved`, `goal_finished`, each with the whole goal. */
    private fun goals(now: ChannelNow, type: String, d: JsonObject?): Result {
        val g = d?.obj("goal") ?: d ?: return Result(now)
        val id = g.str("id") ?: return Result(now)
        if (type == "goal_finished") return Result(now.copy(goals = now.goals.filterNot { it.id == id }))
        val goal = ChannelNowGql.goal(g) ?: return Result(now.copy(goals = now.goals.filterNot { it.id == id }))
        return Result(now.copy(goals = if (now.goals.any { it.id == id }) now.goals.map { if (it.id == id) goal else it } else now.goals + goal))
    }

    /**
     * {top: [{rank, score, entry_key}], event: {entry_key, metadata{login, display_name}}, …}: the IDs of the first ten and the
     * name of who gave just now. All of it can be shown when every other name is known already.
     */
    private fun leaderboard(now: ChannelNow, topic: String, p: JsonObject): Result {
        val board = now.leaderboards.firstOrNull { it.topic == topic } ?: return Result(now, reread = true)
        val names = board.rows.associateTo(HashMap()) { it.userId to (it.login to it.name) }
        (listOfNotNull(p.obj("event")?.let { e -> e.obj("metadata")?.let { e.str("entry_key") to it } }) +
            p.objects("entry_new_rank_context").map { it.str("entry_key") to it }).forEach { (id, who) ->
            val login = who.str("login")?.ifBlank { null }
            if (id != null && login != null) names[id] = login to (who.str("display_name")?.ifBlank { null } ?: login)
        }
        val top = p.objects("top")
        if (top.isEmpty()) return Result(now, reread = true)
        val rows = top.mapNotNull { r ->
            val id = r.str("entry_key") ?: return@mapNotNull null
            val (login, name) = names[id] ?: return Result(now, reread = true)
            Ranked(r.int("rank") ?: return@mapNotNull null, r.long("score") ?: 0, id, login, name)
        }.sortedBy { it.rank }
        return Result(now.copy(leaderboards = now.leaderboards.map { if (it.topic == topic) it.copy(rows = rows) else it }))
    }
}
