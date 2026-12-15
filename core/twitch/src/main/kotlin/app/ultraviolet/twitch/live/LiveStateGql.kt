package app.ultraviolet.twitch.live

import app.ultraviolet.twitch.helix.Poll
import app.ultraviolet.twitch.helix.Prediction
import app.ultraviolet.twitch.playback.PlaybackResolver
import app.ultraviolet.twitch.postGql
import app.ultraviolet.twitch.publicapi.ViewerGql
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import okhttp3.OkHttpClient
import java.time.Instant

/** What is going on in a channel right now, for a viewer who joins mid-way. */
data class LiveSnapshot(
    val poll: Poll? = null,
    val prediction: Prediction? = null,
    val hypeTrain: HypeTrain? = null,
    val pin: PinnedChat? = null,
)

/**
 * The current poll, prediction, hype train and pinned message of a channel, from Twitch's website GraphQL API
 * (anonymous, the web client ID), so a viewer who opens a channel mid-poll sees it at once; Hermes only says what
 * changes from then on. Not an official API. Every field below was checked against the live endpoint on 2026-11-25
 * (it rejects unknown fields by name, and answered with real data for predictions, pins and hype trains; polls had
 * none running, so only the field names of `viewablePoll` are confirmed). If Twitch refuses the query (e.g. starts
 * asking for an integrity token), [snapshot] throws and the caller shows events from the join on.
 */
class LiveStateGql(
    private val http: OkHttpClient,
    private val gqlUrl: String = "https://gql.twitch.tv/gql",
    private val clientId: String = PlaybackResolver.WEB_PLAYER_CLIENT_ID,
) {
    suspend fun snapshot(channelId: String): LiveSnapshot {
        val body = buildJsonObject {
            put("query", QUERY)
            putJsonObject("variables") { put("id", channelId) }
        }
        val text = http.postGql(gqlUrl, clientId, body) { _, t -> t.take(200) }
        return parse(channelId, ViewerGql.parseResponse(text))
    }

    companion object {
        private val QUERY = """
            query LiveState(${'$'}id: ID!) {
              user(id: ${'$'}id) {
                viewablePoll { id title status durationSeconds startedAt endedAt choices { id title votes { total } } }
              }
              channel(id: ${'$'}id) {
                activePredictionEvents { ...Pred }
                lockedPredictionEvents { ...Pred }
                pinnedChatMessages(first: 1) { edges { node {
                  id type endsAt pinnedBy { displayName }
                  pinnedMessage { id sender { id login displayName chatColor } content { text } }
                } } }
                hypeTrain { execution { id expiresAt endedAt endReason progress { goal progression total level { value } } } }
              }
            }
            fragment Pred on PredictionEvent {
              id title status createdAt predictionWindowSeconds lockedAt endedAt winningOutcome { id }
              outcomes { id title color totalPoints totalUsers }
            }
        """.trimIndent()

        /** [data] of the answer (separate for tests). */
        fun parse(channelId: String, data: JsonObject): LiveSnapshot {
            val channel = data.obj("channel")
            return LiveSnapshot(
                poll = data.obj("user")?.obj("viewablePoll")?.let { poll(it) },
                prediction = (channel?.arr("activePredictionEvents").orEmpty() + channel?.arr("lockedPredictionEvents").orEmpty())
                    .firstNotNullOfOrNull { (it as? JsonObject)?.let(::prediction) },
                hypeTrain = channel?.obj("hypeTrain")?.obj("execution")?.let { hypeTrain(channelId, it) },
                pin = channel?.obj("pinnedChatMessages")?.arr("edges")?.firstNotNullOfOrNull { e ->
                    (e as? JsonObject)?.obj("node")?.let { pin(channelId, it) }
                },
            )
        }

        private fun poll(p: JsonObject): Poll? {
            val id = p.str("id") ?: return null
            return Poll(
                id = id,
                title = p.str("title").orEmpty(),
                choices = p.arr("choices").mapNotNull { c ->
                    val o = c as? JsonObject ?: return@mapNotNull null
                    Poll.Choice(o.str("id") ?: return@mapNotNull null, o.str("title").orEmpty(), o.obj("votes")?.long("total")?.toInt() ?: 0)
                },
                status = p.str("status").orEmpty().uppercase(),
                duration = p.long("durationSeconds")?.toInt() ?: 0,
                startedAt = p.str("startedAt").orEmpty(),
                endedAt = p.str("endedAt"),
            )
        }

        private fun prediction(e: JsonObject): Prediction? {
            val id = e.str("id") ?: return null
            return Prediction(
                id = id,
                title = e.str("title").orEmpty(),
                winningOutcomeId = e.obj("winningOutcome")?.str("id"),
                outcomes = e.arr("outcomes").mapNotNull { o ->
                    val x = o as? JsonObject ?: return@mapNotNull null
                    Prediction.Outcome(
                        id = x.str("id") ?: return@mapNotNull null,
                        title = x.str("title").orEmpty(),
                        users = x.long("totalUsers")?.toInt() ?: 0,
                        channelPoints = x.long("totalPoints") ?: 0,
                        color = x.str("color").orEmpty(),
                    )
                },
                predictionWindow = e.long("predictionWindowSeconds")?.toInt() ?: 0,
                status = e.str("status").orEmpty().uppercase(),
                createdAt = e.str("createdAt").orEmpty(),
                endedAt = e.str("endedAt"),
                lockedAt = e.str("lockedAt"),
            )
        }

        private fun hypeTrain(channelId: String, x: JsonObject): HypeTrain? {
            val id = x.str("id") ?: return null
            if (x.str("endedAt") != null) return null // over already: nothing to show to someone joining now
            val progress = x.obj("progress")
            return HypeTrain(
                id = id,
                channelId = channelId,
                level = progress?.obj("level")?.long("value")?.toInt() ?: 1,
                progress = progress?.long("progression") ?: 0,
                goal = progress?.long("goal") ?: 0,
                total = progress?.long("total") ?: 0,
                expiresAtMillis = x.str("expiresAt")?.let { runCatching { Instant.parse(it).toEpochMilli() }.getOrNull() },
            )
        }

        private fun pin(channelId: String, n: JsonObject): PinnedChat? {
            val id = n.str("id") ?: return null
            val m = n.obj("pinnedMessage") ?: return null
            val sender = m.obj("sender")
            return PinnedChat(
                id = id,
                channelId = channelId,
                messageId = m.str("id") ?: id,
                senderId = sender?.str("id").orEmpty(),
                senderLogin = sender?.str("login").orEmpty(),
                senderName = sender?.str("displayName") ?: sender?.str("login").orEmpty(),
                senderColor = sender?.str("chatColor").orEmpty(),
                text = m.obj("content")?.str("text").orEmpty(),
                pinnedBy = n.obj("pinnedBy")?.str("displayName").orEmpty(),
                endsAtMillis = n.str("endsAt")?.let { runCatching { Instant.parse(it).toEpochMilli() }.getOrNull() },
                type = n.str("type") ?: "MOD",
            )
        }
    }
}
