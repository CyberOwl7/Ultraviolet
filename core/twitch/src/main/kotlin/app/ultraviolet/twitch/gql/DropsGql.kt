package app.ultraviolet.twitch.gql

import app.ultraviolet.twitch.TwitchApiException
import app.ultraviolet.twitch.TwitchJson
import app.ultraviolet.twitch.playback.IntegrityGrab
import app.ultraviolet.twitch.playback.PlaybackResolver
import app.ultraviolet.twitch.postGql
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import okhttp3.OkHttpClient
import java.time.Instant

/** One time-based drop of a campaign: watch [requiredMinutes] of the campaign's game, then claim [rewards]. */
data class TimedDrop(
    val id: String,
    val name: String,
    val requiredMinutes: Int,
    val currentMinutes: Int,
    val claimed: Boolean,
    /** The ID to claim it with; Twitch gives it once the drop is earned (and keeps it after the claim). */
    val instanceId: String?,
    /** The drops this one waits for (Twitch's "preconditions"); false: one of them isn't earned yet. */
    val preconditionsMet: Boolean? = null,
    val startAtMillis: Long? = null,
    val endAtMillis: Long? = null,
    val rewards: List<DropReward> = emptyList(),
) {
    /** Earned and not claimed yet: claiming gives the rewards. */
    val claimable: Boolean get() = !claimed && instanceId != null && currentMinutes >= requiredMinutes

    /** 0..1 of the way (1 once claimed). */
    val fraction: Float
        get() = when {
            claimed -> 1f
            requiredMinutes <= 0 -> if (instanceId != null) 1f else 0f
            else -> (currentMinutes.toFloat() / requiredMinutes).coerceIn(0f, 1f)
        }

    /** The picture to show: the first reward's. */
    val imageUrl: String? get() = rewards.firstNotNullOfOrNull { it.imageUrl }
}

data class DropReward(val id: String, val name: String, val imageUrl: String?)

/** A drops campaign of a game: its time-based drops (empty for campaigns read from the dashboard only). */
data class DropCampaign(
    val id: String,
    val name: String,
    val gameId: String?,
    val gameName: String,
    val gameBoxArtUrl: String? = null,
    /** "ACTIVE", "UPCOMING", "EXPIRED" (Twitch's spelling). */
    val status: String = "",
    val startAtMillis: Long? = null,
    val endAtMillis: Long? = null,
    /** Whether the Twitch account is linked to the game's account (some campaigns need that to give anything). */
    val accountLinked: Boolean? = null,
    val linkUrl: String? = null,
    val drops: List<TimedDrop> = emptyList(),
) {
    val active: Boolean get() = status.isEmpty() || status.equals("ACTIVE", ignoreCase = true)

    /** The drop being earned now: the first neither claimed nor claimable whose preconditions are met. */
    val current: TimedDrop? get() = drops.firstOrNull { !it.claimed && !it.claimable && it.preconditionsMet != false }
}

/** A reward already received (the inventory's "game event drops"). */
data class EarnedReward(val id: String, val name: String, val imageUrl: String?, val awardedAtMillis: Long?)

/** The viewer's drops: campaigns in progress (with their drops), other running campaigns, rewards received. */
data class DropsInventory(
    val inProgress: List<DropCampaign>,
    val available: List<DropCampaign> = emptyList(),
    val earned: List<EarnedReward> = emptyList(),
) {
    val claimable: List<Pair<DropCampaign, TimedDrop>>
        get() = inProgress.flatMap { c -> c.drops.filter { it.claimable }.map { c to it } }

    fun drop(dropId: String): Pair<DropCampaign, TimedDrop>? =
        inProgress.firstNotNullOfOrNull { c -> c.drops.firstOrNull { it.id == dropId }?.let { c to it } }
}

/** What Twitch says the viewer earns by watching one channel now (`dropCurrentSession`). */
data class DropSession(val dropId: String, val currentMinutes: Int, val requiredMinutes: Int, val channelId: String? = null)

sealed interface DropClaimResult {
    data object Claimed : DropClaimResult
    /** Claimed before (here, on Twitch's page or in another app): nothing left to do. */
    data object AlreadyClaimed : DropClaimResult
    /** Twitch wants a Client-Integrity token, which only its own website and apps can produce. */
    data object IntegrityRequired : DropClaimResult
    data class Failed(val reason: String) : DropClaimResult
}

/**
 * Twitch drops with the user's twitch.tv *web* login, as Twitch's website reads them (its Inventory page, the drops
 * dashboard and the player's drop progress) and claims them (the Inventory page's Claim button). Not an official
 * API: Twitch can change or refuse it at any time, so it is all in this file and every call fails softly.
 *
 * The persisted query hashes are the website's, as open-source drop tools send them (checked against DevilXD's
 * TwitchDropsMiner, 2026-12); if Twitch retires one the call fails with "PersistedQueryNotFound". The answers' field
 * names come from the same source; nothing here was seen with a real account from this project.
 *
 * Watch progress itself isn't made here: Twitch counts the minutes its player reports ("minute-watched", see
 * `spade/MinuteWatched`), so drops progress only while the app sends those reports or Twitch presence runs.
 */
class DropsGql(
    private val http: OkHttpClient,
    private val webToken: () -> String?,
    private val gqlUrl: String = "https://gql.twitch.tv/gql",
    private val clientId: String = PlaybackResolver.WEB_PLAYER_CLIENT_ID,
    /** Opt-in: a `Client-Integrity` token copied from Twitch's page, sent with the claim. */
    private val integrity: () -> IntegrityToken? = { null },
    /** Automatic integrity tokens from Twitch's page for the claim ([withIntegrity]). */
    private val integrityGrab: IntegrityGrab? = null,
) {
    val hasLogin: Boolean get() = !webToken().isNullOrBlank()

    /**
     * Campaigns in progress (Inventory) plus the other running campaigns (dashboard); null without a web login.
     * The dashboard is optional: when only it fails, the inventory still comes back. Throws when the inventory fails.
     */
    suspend fun inventory(withAvailable: Boolean = true): DropsInventory? {
        val token = webToken()?.takeIf { it.isNotBlank() } ?: return null
        val inventory = parseInventory(persisted("Inventory", INVENTORY_HASH, token) { put("fetchRewardCampaigns", false) })
        if (!withAvailable) return inventory
        val dashboard = runCatching {
            parseDashboard(persisted("ViewerDropsDashboard", DASHBOARD_HASH, token) { put("fetchRewardCampaigns", false) })
        }.getOrNull().orEmpty()
        val started = inventory.inProgress.mapTo(HashSet()) { it.id }
        return inventory.copy(available = dashboard.filter { it.id !in started && it.active })
    }

    /** The drop the viewer earns by watching [channelId] now; null when none (or without a web login). */
    suspend fun currentSession(channelId: String): DropSession? {
        val token = webToken()?.takeIf { it.isNotBlank() } ?: return null
        val data = persisted("DropCurrentSessionContext", CURRENT_SESSION_HASH, token) {
            put("channelID", channelId)
            put("channelLogin", "")
        }
        return parseSession(data)
    }

    /** Claims the earned drop [instanceId] (a [TimedDrop.instanceId]). */
    suspend fun claim(instanceId: String): DropClaimResult {
        val token = webToken()?.takeIf { it.isNotBlank() } ?: return DropClaimResult.Failed("No twitch.tv login")
        return withIntegrity<DropClaimResult>(integrity(), integrityGrab, refused = { it == DropClaimResult.IntegrityRequired }) { copied ->
            try {
                val data = persisted("DropsPage_ClaimDropRewards", CLAIM_HASH, token, copied) {
                    putJsonObject("input") { put("dropInstanceID", instanceId) }
                }
                parseClaim(data)
            } catch (e: TwitchApiException) {
                if (isIntegrity(e.message.orEmpty())) DropClaimResult.IntegrityRequired else DropClaimResult.Failed(e.message.orEmpty().take(120))
            }
        }
    }

    private suspend fun persisted(
        operation: String,
        hash: String,
        token: String,
        integrityToken: IntegrityToken? = null,
        variables: JsonObjectBuilder.() -> Unit,
    ): JsonObject {
        val body = buildJsonObject {
            put("operationName", operation)
            putJsonObject("variables", variables)
            putJsonObject("extensions") {
                putJsonObject("persistedQuery") {
                    put("version", 1)
                    put("sha256Hash", hash)
                }
            }
        }
        val copied = integrityToken
        val text = http.postGql(gqlUrl, copied?.clientId ?: clientId, body, auth = token, headers = copied?.headers().orEmpty()) { _, t -> t.take(200) }
        return parseResponse(text)
    }

    companion object {
        const val INVENTORY_HASH = "8337eb8541b314040b0edde0c09c5c7a2783ba1960aa9edfbf3bac16d0fec404"
        const val DASHBOARD_HASH = "c16bb890cc8ce7647a96ee69cd313d423a378a3dedadf630a1017cde18975feb"
        const val CURRENT_SESSION_HASH = "4d06b702d25d652afb9ef835d2a550031f1cf762b193523a92166f40ea3d142b"
        const val CLAIM_HASH = "a455deea71bdc9015b78eb49f4acfbce8baa7ccbedd28e549bb025bd0f751930"

        /** Twitch's inventory page, where drops can always be claimed by hand. */
        const val INVENTORY_PAGE = "https://www.twitch.tv/drops/inventory"

        fun isIntegrity(text: String): Boolean = text.contains("integrity", ignoreCase = true)

        /** The `data` object; throws [TwitchApiException] when Twitch answered with errors only. */
        fun parseResponse(text: String): JsonObject {
            val root = TwitchJson.parseToJsonElement(text).let { if (it is JsonArray) it.firstOrNull() else it } as? JsonObject
                ?: throw TwitchApiException(200, "Unexpected answer from Twitch")
            val data = root["data"] as? JsonObject
            val error = (root["errors"] as? JsonArray)?.firstOrNull()?.let { ((it as? JsonObject)?.get("message") as? JsonPrimitive)?.contentOrNull }
            if (data == null || (error != null && data.values.all { it is JsonNull })) {
                throw TwitchApiException(200, error ?: "No data from Twitch")
            }
            return data
        }

        fun parseInventory(data: JsonObject): DropsInventory {
            val inventory = data.obj("currentUser")?.obj("inventory") ?: return DropsInventory(emptyList())
            val campaigns = inventory.arr("dropCampaignsInProgress").mapNotNull { campaign(it) }
            val earned = inventory.arr("gameEventDrops").mapNotNull { e ->
                val id = e.str("id") ?: return@mapNotNull null
                EarnedReward(id, e.str("name").orEmpty(), e.str("imageURL"), millis(e.str("lastAwardedAt")))
            }.sortedByDescending { it.awardedAtMillis ?: 0L }
            return DropsInventory(campaigns, earned = earned)
        }

        fun parseDashboard(data: JsonObject): List<DropCampaign> =
            data.obj("currentUser")?.arr("dropCampaigns").orEmpty().mapNotNull { campaign(it) }

        fun parseSession(data: JsonObject): DropSession? {
            val s = data.obj("currentUser")?.obj("dropCurrentSession") ?: return null
            val id = s.str("dropID") ?: return null
            return DropSession(
                dropId = id,
                currentMinutes = s.int("currentMinutesWatched") ?: 0,
                requiredMinutes = s.int("requiredMinutesWatched") ?: 0,
                channelId = s.obj("channel")?.str("id"),
            )
        }

        fun parseClaim(data: JsonObject): DropClaimResult {
            val payload = data["claimDropRewards"] as? JsonObject ?: return DropClaimResult.Failed("No answer from Twitch")
            val status = payload.str("status").orEmpty()
            return when {
                status.equals("ELIGIBLE_FOR_ALL", ignoreCase = true) -> DropClaimResult.Claimed
                status.equals("DROP_INSTANCE_ALREADY_CLAIMED", ignoreCase = true) -> DropClaimResult.AlreadyClaimed
                isIntegrity(status) -> DropClaimResult.IntegrityRequired
                status.isEmpty() -> DropClaimResult.Claimed // Twitch said nothing against it
                else -> DropClaimResult.Failed(status.take(80))
            }
        }

        private fun campaign(c: JsonObject): DropCampaign? {
            val id = c.str("id") ?: return null
            val game = c.obj("game")
            val drops = c.arr("timeBasedDrops").mapNotNull { d ->
                val dropId = d.str("id") ?: return@mapNotNull null
                val self = d.obj("self")
                val required = d.int("requiredMinutesWatched") ?: 0
                val claimed = self?.bool("isClaimed") == true
                TimedDrop(
                    id = dropId,
                    name = d.str("name").orEmpty(),
                    requiredMinutes = required,
                    // Claimed drops can report odd minutes: they are done.
                    currentMinutes = if (claimed) required else self?.int("currentMinutesWatched") ?: 0,
                    claimed = claimed,
                    instanceId = self?.str("dropInstanceID"),
                    preconditionsMet = self?.bool("hasPreconditionsMet"),
                    startAtMillis = millis(d.str("startAt")),
                    endAtMillis = millis(d.str("endAt")),
                    rewards = d.arr("benefitEdges").mapNotNull { edge ->
                        val b = edge.obj("benefit") ?: return@mapNotNull null
                        DropReward(b.str("id").orEmpty(), b.str("name").orEmpty(), b.str("imageAssetURL"))
                    },
                )
            }.sortedWith(compareBy<TimedDrop> { it.requiredMinutes }.thenBy { it.startAtMillis ?: 0L })
            return DropCampaign(
                id = id,
                name = c.str("name").orEmpty(),
                gameId = game?.str("id"),
                gameName = game?.str("displayName") ?: game?.str("name").orEmpty(),
                gameBoxArtUrl = game?.str("boxArtURL"),
                status = c.str("status").orEmpty(),
                startAtMillis = millis(c.str("startAt")),
                endAtMillis = millis(c.str("endAt")),
                accountLinked = c.obj("self")?.bool("isAccountConnected"),
                linkUrl = c.str("accountLinkURL")?.takeIf { it.isNotBlank() },
                drops = drops,
            )
        }

        private fun millis(text: String?): Long? = text?.let { runCatching { Instant.parse(it).toEpochMilli() }.getOrNull() }

        private fun JsonObject.obj(key: String): JsonObject? = this[key] as? JsonObject
        private fun JsonObject.arr(key: String): List<JsonObject> = (this[key] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }
        private fun JsonObject.str(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull
        private fun JsonObject.int(key: String): Int? = (this[key] as? JsonPrimitive)?.let { it.longOrNull ?: it.doubleOrNull?.toLong() }?.toInt()
        private fun JsonObject.bool(key: String): Boolean? = (this[key] as? JsonPrimitive)?.booleanOrNull
    }
}
