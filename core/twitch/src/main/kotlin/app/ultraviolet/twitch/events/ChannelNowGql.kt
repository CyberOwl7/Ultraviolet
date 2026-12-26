package app.ultraviolet.twitch.events

import app.ultraviolet.twitch.TwitchApiException
import app.ultraviolet.twitch.TwitchJson
import app.ultraviolet.twitch.bool
import app.ultraviolet.twitch.gqlQuery
import app.ultraviolet.twitch.int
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

/**
 * Reads [ChannelNow] from Twitch's website API. Not an official one: every field was tried against the live endpoint on
 * 2026-12-26, signed out, with 222 live channels (180 had the gift sub event; none had a sponsor or a charity drive, so of
 * those only the names are confirmed).
 *
 * Twitch turns a whole question down when it no longer knows one field in it. So [read] asks for all parts at once, and if
 * that is refused for each by itself: only what changed goes missing, and isn't asked for again until the app starts anew.
 * Any other error (a timeout at Twitch) is taken as passing: that part is asked for again the next time.
 */
class ChannelNowGql(
    private val http: OkHttpClient,
    /** The twitch.tv login's token: with it the leaderboards say where the viewer stands. */
    private val token: () -> String? = { null },
    private val log: (String) -> Unit = {},
    private val gqlUrl: String = "https://gql.twitch.tv/gql",
    private val clientId: String = PlaybackResolver.WEB_PLAYER_CLIENT_ID,
    private val now: () -> Long = System::currentTimeMillis,
) {
    enum class Part(internal val fields: String) {
        Gifts("hypeTrain { promoExecution { $PROMO } }"),
        Leaderboards("leaderboardTimePeriod leaderboardSet(first: 10) { $BOARDS }"),
        Goals("goals(states: [ACTIVE]) { edges { node { $GOAL } } }"),
        Sponsors("sponsorships(sponsorshipsParams: { $DEVICE }) { $SPONSORS }"),
        Charity("activeCharityCampaign { id charities { id name logoURL } goal { currentContributions targetContributions } donationTotal }"),
    }

    @Volatile private var refused: Set<Part> = emptySet()

    /** What runs in [channelId] now; only the parts in [wanted]. Throws when Twitch can't be reached. */
    suspend fun read(channelId: String, wanted: Set<Part> = Part.entries.toSet()): ChannelNow {
        val parts = wanted - refused
        if (parts.isEmpty()) return ChannelNow()
        val whole = ask(channelId, parts)
        whole.channel?.let { return parsing { parse(it, now()) } }
        if (parts.size == 1) {
            if (!whole.unknown) throw TwitchApiException(200, "Twitch couldn't answer")
            refuse(parts)
            return ChannelNow()
        }
        val found = LinkedHashMap<Part, JsonObject>()
        val unknown = mutableSetOf<Part>()
        for (p in parts) {
            val answer = ask(channelId, setOf(p))
            if (answer.channel != null) found[p] = answer.channel else if (answer.unknown) unknown += p
        }
        // All of them at once is Twitch's trouble, not that of any field.
        if (found.isEmpty()) throw TwitchApiException(200, "Twitch answered none of the channel's events")
        if (unknown.isNotEmpty()) refuse(unknown)
        return parsing { parse(JsonObject(found.values.fold(emptyMap()) { all, channel -> merge(all, channel) }), now()) }
    }

    private fun refuse(parts: Set<Part>) {
        log("Twitch no longer knows: ${parts.joinToString()}")
        refused = refused + parts
    }

    /** The answer's [channel], or null when there was none; [unknown]: because Twitch doesn't know something in the question. */
    private class Answer(val channel: JsonObject?, val unknown: Boolean = false)

    private suspend fun ask(channelId: String, parts: Set<Part>): Answer {
        val query = "query ChannelNow(\$id: ID!) { channel(id: \$id) { id ${parts.sorted().joinToString(" ") { it.fields }} } }"
        val body = gqlQuery(query) { put("id", channelId) }
        val auth = token()
        val text = try {
            http.postGql(gqlUrl, clientId, body, auth)
        } catch (e: TwitchApiException) {
            // A login Twitch no longer takes: all of this can be read without one.
            if (auth == null || e.status != 401) throw e
            http.postGql(gqlUrl, clientId, body)
        }
        val root = parsing { TwitchJson.parseToJsonElement(text) as? JsonObject } ?: throw TwitchApiException(200, "Unexpected answer")
        val data = root.obj("data")
        if (data != null) return Answer(data.obj("channel") ?: JsonObject(emptyMap()))
        val errors = root.objects("errors").ifEmpty { throw TwitchApiException(200, "No data from Twitch") }
        return Answer(null, unknown = errors.any { e -> e.str("message")?.let(UNKNOWN::containsMatchIn) == true })
    }

    companion object {
        /** How the messages begin when a question doesn't fit Twitch's schema (tried on 2026-12-26: the first two). */
        private val UNKNOWN = Regex("^(Cannot query field|Unknown|Field|Argument|Fragment|Variable|Expected|Value|Enum) ")

        private const val REWARD = "id type ... on HypeTrainEmoteReward { emote { id token } } ... on HypeTrainBadgeReward { badge { id title imageURL(size: DOUBLE) } }"
        private const val USER = "user { id login displayName }"
        private const val PROMO = "id expiresAt endedAt progress { level { value } goal progression total } " +
            "config { participationConversionRates { action value } potentialRewards { id level value { $REWARD } } } " +
            "variantTrainDetails { ... on PromoTrainDetails { topGifters(first: 5) { items { edges { node { rank score $USER } } } } sponsorBannerEligibility { shouldShowSponsorLogo } } }"
        private const val RANKING = "id secondsRemaining items { edges { node { rank score $USER } } } myPosition { rank score }"
        private const val BOARDS = "bits { $RANKING } subGift { $RANKING } " +
            "clip { id items { edges { node { rank score clip { slug title url thumbnailURL curator { id login displayName } } } } } }"
        private const val GOAL = "id contributionType state currentContributions targetContributions description customizations { progressBarAccentColor }"
        private const val DEVICE = "deviceMake: \"\", deviceOS: \"\", deviceType: IAB_DEVICE_TYPE_PERSONAL_COMPUTER, platform: \"web\""
        private const val BRAND = "campaignInstance { id advertiser { name colorHexCode imageAsset { lightModeURL darkModeURL } } }"
        private const val SPONSORS = "channelSkin { nextDisableAt advertiser { ctaMessage ctaURL } $BRAND } " +
            "subsidizedSubscriptions { activation { endsAt } communityProgress { current target } $BRAND } " +
            "giftSubMatch { communityProgress { current target } $BRAND }"

        /** Both of [a]'s and [b]'s fields; where both have an object, that one merged too. */
        private fun merge(a: Map<String, kotlinx.serialization.json.JsonElement>, b: Map<String, kotlinx.serialization.json.JsonElement>): Map<String, kotlinx.serialization.json.JsonElement> =
            a + b.mapValues { (k, v) -> val old = a[k]; if (old is JsonObject && v is JsonObject) JsonObject(merge(old, v)) else v }

        /** The answer's `channel` object (separate for tests). */
        fun parse(channel: JsonObject, nowMs: Long): ChannelNow = ChannelNow(
            gifts = channel.obj("hypeTrain")?.obj("promoExecution")?.let { gifts(it) }?.takeIf { !it.over(nowMs) },
            leaderboards = leaderboards(channel, nowMs),
            goals = channel.obj("goals")?.nodes().orEmpty().mapNotNull(::goal),
            sponsors = channel.obj("sponsorships")?.let(::sponsors).orEmpty(),
            charity = channel.obj("activeCharityCampaign")?.let(::charity),
        )

        private fun JsonObject.nodes(): List<JsonObject> = objects("edges").mapNotNull { it.obj("node") }

        private fun gifts(e: JsonObject): GiftEvent? {
            if (e.str("endedAt") != null) return null
            val progress = e.obj("progress") ?: return null
            val config = e.obj("config")
            val variant = e.obj("variantTrainDetails")
            return GiftEvent(
                id = e.str("id") ?: return null,
                filling = progress.obj("level")?.int("value") ?: 1,
                goal = progress.long("goal") ?: 0,
                progress = progress.long("progression") ?: 0,
                total = progress.long("total") ?: 0,
                giftWorth = config?.objects("participationConversionRates")?.firstOrNull { it.str("action") == "TIER_1_GIFTED_SUB" }?.long("value") ?: 0,
                endsAtMillis = LiveEventParser.millis(e["expiresAt"]),
                rewards = config?.objects("potentialRewards").orEmpty().mapNotNull { r -> r.obj("value")?.let { reward(r.int("level") ?: 0, it) } }.sortedBy { it.level },
                topGifters = variant?.obj("topGifters")?.obj("items")?.nodes().orEmpty().mapNotNull(::ranked),
                partnerShown = variant?.obj("sponsorBannerEligibility")?.bool("shouldShowSponsorLogo") == true,
            )
        }

        /** An emote or badge that a level unlocks. */
        internal fun reward(level: Int, r: JsonObject): LevelReward? {
            r.obj("emote")?.let { e ->
                val id = e.str("id") ?: return null
                return LevelReward(level, id, e.str("token").orEmpty(), emoteUrl(id))
            }
            val badge = r.obj("badge") ?: return null
            return LevelReward(level, r.str("id") ?: return null, badge.str("title").orEmpty(), badge.str("imageURL")?.let(::https), badge = true)
        }

        internal fun emoteUrl(id: String) = "https://static-cdn.jtvnw.net/emoticons/v2/$id/default/dark/2.0"

        private fun ranked(n: JsonObject): Ranked? {
            val user = n.obj("user") ?: return null
            val login = user.str("login") ?: return null
            return Ranked(n.int("rank") ?: return null, n.long("score") ?: 0, user.str("id").orEmpty(), login, user.str("displayName")?.ifBlank { null } ?: login)
        }

        private fun leaderboards(channel: JsonObject, nowMs: Long): List<Leaderboard> {
            val set = channel.obj("leaderboardSet") ?: return emptyList()
            val period = when (channel.str("leaderboardTimePeriod")) {
                "DAY" -> Leaderboard.Period.Day
                "WEEK" -> Leaderboard.Period.Week
                "MONTH" -> Leaderboard.Period.Month
                "ALLTIME", "ALL_TIME" -> Leaderboard.Period.AllTime
                else -> Leaderboard.Period.Unknown
            }
            fun users(kind: Leaderboard.Kind, b: JsonObject) = Leaderboard(
                kind = kind,
                // Its ID is the topic's, plus who asked ("-loggedout" or the user's ID).
                topic = b.str("id")?.substringBeforeLast('-', "")?.ifEmpty { null }?.let { "leaderboard-events-v1.$it" },
                period = period,
                rows = b.obj("items")?.nodes().orEmpty().mapNotNull(::ranked),
                own = b.obj("myPosition")?.let { p -> p.int("rank")?.takeIf { it > 0 }?.let { Leaderboard.Place(it, p.long("score") ?: 0) } },
                endsAtMillis = b.long("secondsRemaining")?.takeIf { it > 0 }?.let { nowMs + it * 1000 },
            )
            return listOfNotNull(
                set.obj("subGift")?.let { users(Leaderboard.Kind.Gifts, it) },
                set.obj("bits")?.let { users(Leaderboard.Kind.Bits, it) },
                set.obj("clip")?.let { b ->
                    Leaderboard(Leaderboard.Kind.Clips, null, period, b.obj("items")?.nodes().orEmpty().mapNotNull(::clip))
                },
            ).filter { it.rows.isNotEmpty() }
        }

        private fun clip(n: JsonObject): Ranked? {
            val c = n.obj("clip") ?: return null
            val by = c.obj("curator")
            return Ranked(
                rank = n.int("rank") ?: return null, score = n.long("score") ?: 0,
                userId = by?.str("id").orEmpty(), login = by?.str("login").orEmpty(), name = by?.str("displayName").orEmpty(),
                clip = RankedClip(c.str("slug") ?: return null, c.str("title").orEmpty(), c.str("url")?.let(::https) ?: return null, c.str("thumbnailURL")?.let(::https)),
            )
        }

        internal fun goal(g: JsonObject): CreatorGoal? {
            if ((g.str("state") ?: "ACTIVE") != "ACTIVE") return null
            return CreatorGoal(
                id = g.str("id") ?: return null,
                type = g.str("contributionType").orEmpty(),
                description = g.str("description").orEmpty().trim(),
                current = g.long("currentContributions") ?: 0,
                target = g.long("targetContributions") ?: 0,
                color = color(g.obj("customizations")?.str("progressBarAccentColor") ?: g.str("progressBarAccentColor")),
            )
        }

        private fun sponsors(s: JsonObject): List<Sponsor> {
            fun sponsor(kind: Sponsor.Kind, o: JsonObject): Sponsor? {
                val campaign = o.obj("campaignInstance")
                val brand = campaign?.obj("advertiser") ?: return null
                val cta = o.obj("advertiser")
                val progress = o.obj("communityProgress")
                return Sponsor(
                    id = campaign.str("id") ?: return null,
                    kind = kind,
                    name = brand.str("name")?.ifBlank { null } ?: return null,
                    message = cta?.str("ctaMessage").orEmpty().trim(),
                    url = cta?.str("ctaURL")?.let(::https),
                    logoUrl = brand.obj("imageAsset")?.let { it.str("darkModeURL")?.ifBlank { null } ?: it.str("lightModeURL") }?.let(::https),
                    color = color(brand.str("colorHexCode")),
                    current = progress?.long("current") ?: 0,
                    target = progress?.long("target") ?: 0,
                    endsAtMillis = LiveEventParser.millis(o["nextDisableAt"]) ?: LiveEventParser.millis(o.obj("activation")?.get("endsAt")),
                )
            }
            return listOfNotNull(
                s.obj("subsidizedSubscriptions")?.let { sponsor(Sponsor.Kind.SubDiscount, it) },
                s.obj("giftSubMatch")?.let { sponsor(Sponsor.Kind.GiftMatch, it) },
                s.obj("channelSkin")?.let { sponsor(Sponsor.Kind.Banner, it) },
            )
        }

        private fun charity(c: JsonObject): CharityDrive? {
            val first = c.objects("charities").firstOrNull()
            val goal = c.obj("goal")
            return CharityDrive(
                id = c.str("id") ?: return null,
                name = first?.str("name").orEmpty(),
                logoUrl = first?.str("logoURL")?.let(::https),
                raised = goal?.long("currentContributions") ?: c.long("donationTotal") ?: 0,
                target = goal?.long("targetContributions") ?: 0,
            )
        }
    }
}
