package app.ultraviolet.twitch.events

import app.ultraviolet.twitch.bool
import app.ultraviolet.twitch.gqlData
import app.ultraviolet.twitch.gqlQuery
import app.ultraviolet.twitch.int
import app.ultraviolet.twitch.live.HypeTrain
import app.ultraviolet.twitch.live.LiveEventParser
import app.ultraviolet.twitch.long
import app.ultraviolet.twitch.obj
import app.ultraviolet.twitch.objects
import app.ultraviolet.twitch.parsing
import app.ultraviolet.twitch.playback.PlaybackResolver
import app.ultraviolet.twitch.postGql
import app.ultraviolet.twitch.str
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.put
import okhttp3.OkHttpClient

/** The kinds of hype train Twitch runs, each with something of its own to win. */
enum class TrainKind {
    Regular,
    /** Rare; viewers get a Golden Kappa. */
    GoldenKappa,
    /** From a certain level on, gift subs are cheaper for a while. */
    Treasure,
    /** One emote out of a pool, for a day. */
    Mythic,
    /** Emotes for people in chat; more of them with each level. */
    Community,
    /** A chest (Twitch's website says piñata) that breaks open. */
    Chest,
}

/** What a train has beyond its level: what kind it is, who drives it, what there is to win. */
data class TrainDetails(
    val kind: TrainKind = TrainKind.Regular,
    /** The other channels it runs in at the same time. */
    val sharedWith: List<String> = emptyList(),
    /** Twitch's fast mode: more time and progress for a while. */
    val fast: Boolean = false,
    val record: Mark = Mark.No,
    /** The highest level a train ever reached in this channel, or null. */
    val bestLevel: Int? = null,
    val conductors: List<Conductor> = emptyList(),
    /** What the level being filled unlocks (one of them each). */
    val rewards: List<LevelReward> = emptyList(),
    /** The streamer's colour for it (`#RRGGBB`), or null. */
    val color: String? = null,
    /** Points one Tier 1 gift sub counts for; 0 when Twitch doesn't say. */
    val giftWorth: Long = 0,
    val discount: Discount? = null,
    val community: Community? = null,
    /** The mythic train's emote, or what comes out of the chest. */
    val prize: LevelReward? = null,
) {
    /** How close something is. */
    enum class Mark {
        No, Near, Reached;

        companion object {
            fun of(state: String?): Mark = when (state) {
                "REACHED" -> Reached
                "APPROACHING" -> Near
                else -> No
            }
        }
    }

    /** Who gives the most, in subs or in Bits, and how much. */
    data class Conductor(val bits: Boolean, val userId: String, val login: String, val name: String, val pictureUrl: String?, val amount: Long)

    /** A treasure train's: [percent] off gift subs from [level] on. */
    data class Discount(val percent: Int, val level: Int, val mark: Mark = Mark.No)

    /** A community train's: [emotes] go to people in chat, [next] of them after another level; nothing before [level]. */
    data class Community(val emotes: Int, val next: Int, val level: Int, val reached: Boolean)
}

/** A train that starts if [eventsLeft] more people cheer or give subs in time. */
data class ApproachingTrain(
    val id: String, val channelId: String, val kind: TrainKind, val eventsLeft: Int?, val expiresAtMillis: Long?, val discount: TrainDetails.Discount? = null,
)

/** What [HypeTrainGql] found: a running train, one about to start, or neither. */
data class TrainState(val train: HypeTrain?, val approaching: ApproachingTrain?)

/**
 * The running hype train with everything Twitch's website knows of it. Asked for again with each live message, which only
 * have the level and its progress. Not an official API: tried signed out on 2026-12-26 with four running trains (one a
 * community train) and one about to start; the other kinds are as the website reads them.
 */
class HypeTrainGql(
    private val http: OkHttpClient,
    private val gqlUrl: String = "https://gql.twitch.tv/gql",
    private val clientId: String = PlaybackResolver.WEB_PLAYER_CLIENT_ID,
) {
    suspend fun current(channelId: String): TrainState {
        val text = http.postGql(gqlUrl, clientId, gqlQuery(QUERY) { put("id", channelId) })
        return parsing { parse(channelId, gqlData(text)) }
    }

    companion object {
        private const val REWARD = "id type ... on HypeTrainEmoteReward { emote { id token } } ... on HypeTrainBadgeReward { badge { id title imageURL(size: DOUBLE) } }"
        private const val DISCOUNT = "discountPercentage discountLevelThreshold"
        private val QUERY = """
            query HypeTrainNow(${'$'}id: ID!) { channel(id: ${'$'}id) { id hypeTrain {
              approaching { id expiresAt isGoldenKappaTrain isTreasureTrain hypeTrainType treasureTrainDetails { $DISCOUNT } eventsRemaining { events secondsRemaining } }
              execution {
                id expiresAt endedAt isGoldenKappaTrain isTreasureTrain isFastMode
                progress { level { value rewards { $REWARD } } goal progression total allTimeHighState }
                conductors { source participation { source action quantity } user { id login displayName profileImageURL(width: 50) } }
                config { primaryHexColor willUseCreatorColor participationConversionRates { action value } }
                allTimeHigh { level { value } }
                sharedHypeTrainDetails { sharedProgress { user { id displayName } } }
                treasureTrainDetails { $DISCOUNT status }
                variantTrainDetails {
                  __typename
                  ... on CommunityTrainDetails { status currentRewardAmount rewardLevelThreshold nextRewardAmount }
                  ... on MythicTrainDetails { selectedEmote { id token } }
                  ... on PinataTrainDetails { breakRewardEmote { id token } }
                }
              }
            } } }
        """.trimIndent()

        /** [data] of the answer (separate for tests). */
        fun parse(channelId: String, data: JsonObject): TrainState {
            val trains = data.obj("channel")?.obj("hypeTrain")
            return TrainState(
                train = trains?.obj("execution")?.takeIf { it.str("id") != null && it.str("endedAt") == null }
                    ?.let { LiveEventParser.hypeTrainExecution(channelId, it).copy(details = details(channelId, it)) },
                approaching = trains?.obj("approaching")?.let { approaching(channelId, it) },
            )
        }

        private fun approaching(channelId: String, a: JsonObject): ApproachingTrain? = ApproachingTrain(
            id = a.str("id") ?: return null,
            channelId = channelId,
            kind = kind(a, a.str("hypeTrainType")),
            // Each says how many are missing until when: earlier ones run out, then more are missing. The least is now.
            eventsLeft = a.objects("eventsRemaining").mapNotNull { it.int("events") }.minOrNull(),
            expiresAtMillis = LiveEventParser.millis(a["expiresAt"]),
            discount = a.obj("treasureTrainDetails")?.let(::discount),
        )

        private fun kind(train: JsonObject, type: String?): TrainKind = when {
            train.bool("isGoldenKappaTrain") == true -> TrainKind.GoldenKappa
            train.bool("isTreasureTrain") == true -> TrainKind.Treasure
            type == null -> TrainKind.Regular
            type.startsWith("Mythic", ignoreCase = true) -> TrainKind.Mythic
            type.startsWith("Community", ignoreCase = true) -> TrainKind.Community
            type.startsWith("Pinata", ignoreCase = true) -> TrainKind.Chest
            else -> TrainKind.Regular
        }

        private fun discount(d: JsonObject): TrainDetails.Discount? = TrainDetails.Discount(
            percent = d.int("discountPercentage")?.takeIf { it > 0 } ?: return null,
            level = d.int("discountLevelThreshold") ?: 0,
            mark = TrainDetails.Mark.of(d.str("status")),
        )

        private fun emote(level: Int, e: JsonObject?): LevelReward? {
            val id = e?.str("id") ?: return null
            return LevelReward(level, id, e.str("token").orEmpty(), ChannelNowGql.emoteUrl(id))
        }

        private fun details(channelId: String, t: JsonObject): TrainDetails {
            val progress = t.obj("progress")
            val level = progress?.obj("level")
            val config = t.obj("config")
            val variant = t.obj("variantTrainDetails")
            val number = level?.int("value") ?: 1
            return TrainDetails(
                kind = kind(t, variant?.str("__typename")),
                sharedWith = t.obj("sharedHypeTrainDetails")?.objects("sharedProgress").orEmpty().mapNotNull { it.obj("user") }
                    .filter { it.str("id") != channelId }.mapNotNull { it.str("displayName")?.ifBlank { null } },
                fast = t.bool("isFastMode") == true,
                record = TrainDetails.Mark.of(progress?.str("allTimeHighState")),
                bestLevel = t.obj("allTimeHigh")?.obj("level")?.int("value"),
                conductors = t.objects("conductors").mapNotNull(::conductor),
                // Past the last level Twitch lists the same one many times.
                rewards = level?.objects("rewards").orEmpty().mapNotNull { ChannelNowGql.reward(number, it) }.distinctBy { it.id },
                color = if (config?.bool("willUseCreatorColor") == true) color(config.str("primaryHexColor")) else null,
                giftWorth = config?.objects("participationConversionRates")?.firstOrNull { it.str("action") == "TIER_1_GIFTED_SUB" }?.long("value") ?: 0,
                discount = t.obj("treasureTrainDetails")?.let(::discount),
                community = variant?.takeIf { it.int("rewardLevelThreshold") != null }?.let { v ->
                    TrainDetails.Community(v.int("currentRewardAmount") ?: 0, v.int("nextRewardAmount") ?: 0, v.int("rewardLevelThreshold") ?: 0, v.str("status") == "REACHED")
                },
                prize = emote(number, variant?.obj("selectedEmote") ?: variant?.obj("breakRewardEmote")),
            )
        }

        private fun conductor(c: JsonObject): TrainDetails.Conductor? {
            val user = c.obj("user") ?: return null
            val login = user.str("login") ?: return null
            val source = c.str("source")
            return TrainDetails.Conductor(
                bits = source == "BITS",
                userId = user.str("id").orEmpty(), login = login, name = user.str("displayName")?.ifBlank { null } ?: login,
                pictureUrl = user.str("profileImageURL")?.let(::https),
                // Of what they lead in: subs and gifts, or Bits however spent.
                amount = c.objects("participation").filter { it.str("source") == source }.sumOf { it.long("quantity") ?: 0 },
            )
        }
    }
}
