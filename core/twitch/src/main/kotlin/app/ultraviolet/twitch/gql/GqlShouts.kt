package app.ultraviolet.twitch.gql

import app.ultraviolet.twitch.bool
import app.ultraviolet.twitch.gqlQuery
import app.ultraviolet.twitch.int
import app.ultraviolet.twitch.obj
import app.ultraviolet.twitch.objects
import app.ultraviolet.twitch.playback.IntegrityGrab
import app.ultraviolet.twitch.playback.PlaybackResolver
import app.ultraviolet.twitch.randomHexId
import app.ultraviolet.twitch.str
import app.ultraviolet.twitch.text.CoreText
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import okhttp3.OkHttpClient
import java.time.Instant

/** What Twitch says this account may do with Shouts (`creatorMessagesAvailable`). */
data class ShoutAccess(
    val viewerId: String,
    /** The account has got a Shout before, so it has an inbox. */
    val hasReceived: Boolean,
    val unread: Int,
    /** The account may send Shouts to its own viewers. */
    val canSend: Boolean,
)

/** A piece of a Shout's text: words, or a Twitch emote. */
sealed interface ShoutPart {
    data class Text(val text: String) : ShoutPart
    data class Emote(val id: String, val code: String) : ShoutPart
}

/** The clip attached to a Shout. */
data class ShoutClip(val slug: String, val title: String, val thumbnailUrl: String?, val url: String)

/** A bonus the streamer attached to a Shout: [points] channel points. */
data class ShoutBonus(val points: Int, val claimed: Boolean)

/** A Shout the account received. */
data class ReceivedShout(
    val id: String,
    val fromId: String,
    val fromLogin: String,
    val fromName: String,
    val fromAvatar: String?,
    val body: List<ShoutPart>,
    val sentAtMs: Long,
    /** Which viewer group it was sent to (Twitch's name for it, see [ShoutGroup.type]). */
    val group: String,
    val public: Boolean,
    val seen: Boolean,
    val clip: ShoutClip?,
    val bonus: ShoutBonus?,
)

/** A Shout the account sent. */
data class SentShout(
    val id: String,
    val body: List<ShoutPart>,
    val sentAtMs: Long,
    val group: String,
    val recipients: Int,
    val views: Int,
    val clip: ShoutClip?,
)

/** A group of the streamer's viewers, built by Twitch, that a Shout can go to. */
data class ShoutGroup(
    /** Twitch's name for it, e.g. `NEW_FOLLOWERS`. */
    val type: String,
    val viewers: Int,
    /** False while it waits for its next Shout (one per group and day). */
    val canSend: Boolean,
    val lastSentAtMs: Long?,
) {
    /** Anyone can read a Shout to this group on the streamer's channel page; to the others only the group can. */
    val public: Boolean get() = type == PUBLIC_GROUP
    /** Twitch wants a clip with a Shout to this group, unless the channel has none. */
    val needsClip: Boolean get() = type == "NEW_FOLLOWERS" || type == "NEW_SUBSCRIBERS"

    companion object {
        /** "Regulars & More". */
        const val PUBLIC_GROUP = "ENGAGED_FOLLOWERS"
    }
}

/** An emote a Shout can be reacted to with. [emoteId] is null for the plain thumbs-up (`LIKE`). */
data class ShoutReaction(val type: String, val emoteId: String?)

/** The reactions to one Shout. */
data class ShoutReactions(
    /** What this Shout's streamer lets viewers react with. */
    val available: List<ShoutReaction> = emptyList(),
    /** Reaction type → how many. */
    val counts: Map<String, Int> = emptyMap(),
    /** The types the account reacted with. */
    val mine: Set<String> = emptySet(),
)

/** A page of Shouts, newest first, and where the next (older) page starts; null at the end. */
data class ShoutPage<T>(val shouts: List<T>, val olderCursor: String?)

/** How a request about Shouts went. */
sealed interface ShoutResult<out T> {
    data class Ok<T>(val value: T) : ShoutResult<T>
    /** No twitch.tv web login, or Twitch no longer takes it. */
    data object NoWebLogin : ShoutResult<Nothing>
    data object NeedsIntegrity : ShoutResult<Nothing>
    /** Twitch turned it down with this code, e.g. `AUTOMOD_REJECTED`. */
    data class Refused(val code: String) : ShoutResult<Nothing>
    data class Failed(val reason: String) : ShoutResult<Nothing>
}

/**
 * Twitch's Streamer Shouts: after a stream, a streamer sends a message to a group of viewers, who find it in their
 * Shouts inbox and can react but not reply. Only some accounts have it, and Twitch says which ([access]).
 *
 * There is no public API. These are the requests of Twitch's website, which calls the feature "creator messages"
 * (read from its public scripts on Dec 23, 2026), sent with the twitch.tv web login like [GqlWhispers]. Unofficial:
 * Twitch can change them at any time. Never throws.
 */
class GqlShouts(
    private val http: OkHttpClient,
    private val webToken: () -> String?,
    private val gqlUrl: String = "https://gql.twitch.tv/gql",
    private val clientId: String = PlaybackResolver.WEB_PLAYER_CLIENT_ID,
    private val deviceId: String = randomHexId(),
    private val integrity: () -> IntegrityToken? = { null },
    private val integrityGrab: IntegrityGrab? = null,
) {
    /** What the account may do. An answer without the feature in it is a [ShoutResult.Failed], never "allowed". */
    suspend fun access(): ShoutResult<ShoutAccess> = send(ACCESS, {}) { data ->
        val a = data.obj("creatorMessagesAvailable") ?: return@send null
        ShoutAccess(
            viewerId = data.obj("currentUser")?.str("id") ?: return@send null,
            hasReceived = a.bool("hasReceived") == true,
            unread = a.int("unreadCount") ?: 0,
            canSend = a.bool("isEligibleCreator") == true,
        )
    }

    suspend fun received(cursor: String? = null, count: Int = PAGE): ShoutResult<ShoutPage<ReceivedShout>> =
        send(RECEIVED, { page(cursor, count) }) { parsePage(it.obj("creatorMessageFeed"), ::parseReceived) }

    suspend fun sent(cursor: String? = null, count: Int = PAGE): ShoutResult<ShoutPage<SentShout>> =
        send(SENT, { page(cursor, count) }) { parsePage(it.obj("creatorSentMessages"), ::parseSent) }

    /** The viewer groups a Shout can go to now, and the ones waiting for their next. */
    suspend fun groups(): ShoutResult<List<ShoutGroup>> = send(GROUPS, {}) { data ->
        data.obj("creatorMessagingCohorts")?.objects("cohorts")?.mapNotNull { c ->
            ShoutGroup(
                type = c.str("cohortType")?.takeIf { it != "UNKNOWN" } ?: return@mapNotNull null,
                viewers = c.int("viewerCount") ?: 0,
                canSend = c.bool("canSend") == true,
                lastSentAtMs = millis(c.str("lastSentAt")),
            )
        }
    }

    /** Sends [text] to every viewer in the group [group], with the clip [clipSlug]. The value: how many get it. */
    suspend fun sendShout(group: String, text: String, clipSlug: String?): ShoutResult<Int> =
        mutate(SEND, "createCreatorMessage", {
            put("cohortType", group)
            putJsonArray("body") { addJsonObject { put("text", text) } }
            if (clipSlug != null) putJsonArray("clips") { addJsonObject { put("slug", clipSlug) } }
        }) { it.int("recipientCount") ?: 0 }

    suspend fun markRead(id: String): ShoutResult<Unit> = mutate(MARK_READ, "markCreatorMessageRead", { put("messageID", id) }) {}

    /** The inbox was opened: the unread count on the website's button goes back to 0. */
    suspend fun markBadgeSeen(): ShoutResult<Unit> = send(BADGE_SEEN, {}) {}

    /** Takes a received Shout out of the account's inbox. */
    suspend fun deleteReceived(id: String): ShoutResult<Unit> =
        mutate(DELETE_RECEIVED, "deleteCreatorMessageForViewer", { put("messageID", id) }) {}

    /** Deletes a Shout the account sent, for everyone who got it. */
    suspend fun deleteSent(id: String): ShoutResult<Unit> = mutate(DELETE_SENT, "deleteCreatorMessage", { put("messageID", id) }) {}

    /** Claims the channel points that came with a Shout. */
    suspend fun claimBonus(id: String): ShoutResult<Unit> = mutate(CLAIM, "claimCreatorMessageAction", {
        put("messageID", id)
        put("actionType", BONUS)
    }) {}

    /** The reactions to a Shout by the streamer [creatorId]. */
    suspend fun reactions(id: String, creatorId: String): ShoutResult<ShoutReactions> = send(REACTIONS, {
        putJsonArray("keys") { addJsonObject { put("id", id); put("type", CONTENT_TYPE) } }
        put("channel", creatorId)
    }) { data ->
        ShoutReactions(
            available = data.obj("availableReactionsByContentType")?.objects("reactions").orEmpty().mapNotNull(::parseReaction),
            counts = parseCounts(data.obj("aggregateReactionsBreakdownByContentKeys")?.objects("totals")?.firstOrNull()),
            mine = parseMine(data.obj("currentReactionsByContentKeys")?.objects("reactions")?.firstOrNull()),
        )
    }

    /** Adds ([on]) or takes back the reaction [type]. */
    suspend fun react(id: String, creatorId: String, type: String, on: Boolean): ShoutResult<Unit> =
        mutate(if (on) REACT else UNREACT, if (on) "addReactionByContentKey" else "removeReactionByContentKey", {
            put("channelID", creatorId)
            put("contentID", id)
            put("contentType", CONTENT_TYPE)
            put("reactionType", type)
        }) {}

    /** A mutation whose answer, under [field], has an `error { code }` when Twitch turned it down. */
    private suspend fun <T : Any> mutate(
        query: String,
        field: String,
        input: JsonObjectBuilder.() -> Unit,
        read: (JsonObject) -> T,
    ): ShoutResult<T> {
        var refusal: String? = null
        val result = send(query, { putJsonObject("input", input) }) { data ->
            val answer = data.obj(field) ?: return@send null
            answer.obj("error")?.let { refusal = it.str("code") ?: "UNKNOWN"; return@send null }
            read(answer)
        }
        return refusal?.let { ShoutResult.Refused(it) } ?: result
    }

    /** [read] gives null for an answer that lacks what was asked for. */
    private suspend fun <T : Any> send(query: String, vars: JsonObjectBuilder.() -> Unit, read: (JsonObject) -> T?): ShoutResult<T> {
        val token = webToken()?.takeIf { it.isNotBlank() } ?: return ShoutResult.NoWebLogin
        val body = gqlQuery(query, variables = vars)
        return when (val answer = http.signedGql(gqlUrl, clientId, body, token, deviceId, integrity(), integrityGrab)) {
            SignedAnswer.LoginRejected -> ShoutResult.NoWebLogin
            SignedAnswer.NeedsIntegrity -> ShoutResult.NeedsIntegrity
            is SignedAnswer.Failed -> ShoutResult.Failed(answer.reason)
            is SignedAnswer.Data -> answer.data?.let(read)?.let { ShoutResult.Ok(it) } ?: ShoutResult.Failed(CoreText.NO_DATA())
        }
    }

    companion object {
        /** The longest Shout Twitch's website lets a streamer write. */
        const val MAX_LENGTH = 500
        private const val PAGE = 20
        private const val CONTENT_TYPE = "CREATOR_MESSAGE"
        private const val BONUS = "CHANNEL_POINTS_BONUS"

        private const val TEXT = "body { ... on StoryPlainTextToken { plainText } ... on StoryEmoteToken { id emoteCode } }"
        private const val CLIPS = "clips { slug title url assets { aspectRatio thumbnailURL(height: 272) } }"
        private const val REACTION = "type asset { ... on Emote { id } }"

        private const val ACCESS =
            "query UvShoutAccess { creatorMessagesAvailable { hasReceived unreadCount isEligibleCreator } currentUser { id } }"
        private const val GROUPS =
            "query UvShoutGroups { creatorMessagingCohorts { cohorts { cohortType viewerCount canSend lastSentAt } } }"
        private const val RECEIVED =
            "query UvShoutsReceived(\$first: Int, \$after: Cursor) { creatorMessageFeed(first: \$first, after: \$after) { " +
                "edges { node { id creator { id login displayName profileImageURL(width: 70) } $TEXT sentAt cohortType isPublic lastSeenAt " +
                "$CLIPS actions { type isClaimed value } } } pageInfo { hasNextPage endCursor } } }"
        private const val SENT =
            "query UvShoutsSent(\$first: Int, \$after: Cursor) { creatorSentMessages(first: \$first, after: \$after) { " +
                "edges { node { id $TEXT sentAt cohortType recipientCount viewCount $CLIPS } } pageInfo { hasNextPage endCursor } } }"
        private const val SEND =
            "mutation UvSendShout(\$input: CreateCreatorMessageInput!) { createCreatorMessage(input: \$input) { " +
                "message { id } recipientCount error { code } } }"
        private const val MARK_READ =
            "mutation UvShoutRead(\$input: MarkCreatorMessageReadInput!) { markCreatorMessageRead(input: \$input) { error { code } } }"
        private const val BADGE_SEEN = "mutation UvShoutsSeen { markCreatorMessagesBadgeSeen { badgeSeenAt } }"
        private const val DELETE_RECEIVED =
            "mutation UvShoutDelete(\$input: DeleteCreatorMessageForViewerInput!) { deleteCreatorMessageForViewer(input: \$input) { error { code } } }"
        private const val DELETE_SENT =
            "mutation UvShoutUnsend(\$input: DeleteCreatorMessageInput!) { deleteCreatorMessage(input: \$input) { error { code } } }"
        private const val CLAIM =
            "mutation UvShoutClaim(\$input: ClaimCreatorMessageActionInput!) { claimCreatorMessageAction(input: \$input) { error { code } } }"
        private const val REACTIONS =
            "query UvShoutReactions(\$keys: [ReactionsContentKey!]!, \$channel: ID) { " +
                "availableReactionsByContentType(contentType: CREATOR_MESSAGE, channelID: \$channel) { reactions { $REACTION } } " +
                "aggregateReactionsBreakdownByContentKeys(contentKeys: \$keys) { totals { totalBreakdown { count reaction { type } } } } " +
                "currentReactionsByContentKeys(contentKeys: \$keys) { reactions { reaction { type } reactions { type } } } }"
        private const val REACT =
            "mutation UvShoutReact(\$input: AddReactionByContentKeyInput!) { addReactionByContentKey(input: \$input) { error { code } } }"
        private const val UNREACT =
            "mutation UvShoutUnreact(\$input: RemoveReactionByContentKeyInput!) { removeReactionByContentKey(input: \$input) { error { code } } }"

        /** The Hermes topic that says a Shout came in (needs the web login's own user ID). */
        fun topic(userId: String) = "creator-messages-available.$userId"

        /** The unread count in a message on [topic] (`{"type":"UNREAD","unread":{"hasReceived":true,"unreadCount":1}}`), or null. */
        fun unreadIn(payload: JsonObject): Int? = payload.obj("unread")?.int("unreadCount")

        private fun JsonObjectBuilder.page(cursor: String?, count: Int) {
            put("first", count)
            if (cursor != null) put("after", cursor)
        }

        private fun millis(rfc3339: String?): Long? = rfc3339?.let { runCatching { Instant.parse(it).toEpochMilli() }.getOrNull() }

        private fun <T> parsePage(connection: JsonObject?, read: (JsonObject) -> T?): ShoutPage<T>? {
            connection ?: return null
            val info = connection.obj("pageInfo")
            return ShoutPage(
                connection.objects("edges").mapNotNull { it.obj("node")?.let(read) },
                info?.str("endCursor")?.takeIf { info.bool("hasNextPage") == true && it.isNotEmpty() },
            )
        }

        private fun parseReceived(m: JsonObject): ReceivedShout? {
            val creator = m.obj("creator") ?: return null
            val login = creator.str("login") ?: return null
            return ReceivedShout(
                id = m.str("id") ?: return null,
                fromId = creator.str("id") ?: return null,
                fromLogin = login,
                fromName = creator.str("displayName")?.ifBlank { null } ?: login,
                fromAvatar = creator.str("profileImageURL"),
                body = parseBody(m),
                sentAtMs = millis(m.str("sentAt")) ?: return null,
                group = m.str("cohortType").orEmpty(),
                public = m.bool("isPublic") == true,
                seen = m.str("lastSeenAt") != null,
                clip = parseClip(m),
                bonus = m.objects("actions").firstOrNull { it.str("type") == BONUS }
                    ?.let { ShoutBonus(it.int("value") ?: 0, it.bool("isClaimed") == true) },
            )
        }

        private fun parseSent(m: JsonObject): SentShout? = SentShout(
            id = m.str("id") ?: return null,
            body = parseBody(m),
            sentAtMs = millis(m.str("sentAt")) ?: return null,
            group = m.str("cohortType").orEmpty(),
            recipients = m.int("recipientCount") ?: 0,
            views = m.int("viewCount") ?: 0,
            clip = parseClip(m),
        )

        private fun parseBody(m: JsonObject): List<ShoutPart> = m.objects("body").mapNotNull { t ->
            t.str("plainText")?.let { return@mapNotNull ShoutPart.Text(it) }
            ShoutPart.Emote(t.str("id") ?: return@mapNotNull null, t.str("emoteCode").orEmpty())
        }

        private fun parseClip(m: JsonObject): ShoutClip? {
            val c = m.objects("clips").firstOrNull() ?: return null
            val slug = c.str("slug") ?: return null
            // The wide picture; a clip edited for phones has an upright one as well.
            val assets = c.objects("assets")
            val wide = assets.firstOrNull { (it.str("aspectRatio")?.toDoubleOrNull() ?: 0.0) > 1 } ?: assets.firstOrNull()
            return ShoutClip(slug, c.str("title").orEmpty(), wide?.str("thumbnailURL"), c.str("url")?.ifBlank { null } ?: ClipLinks.url(slug))
        }

        private fun parseReaction(r: JsonObject): ShoutReaction? {
            // The website leaves out PRAISE, a type it no longer offers.
            val type = r.str("type")?.takeIf { it != "UNKNOWN" && it != "PRAISE" } ?: return null
            return ShoutReaction(type, r.obj("asset")?.str("id")?.takeIf { type != "LIKE" })
        }

        private fun parseCounts(total: JsonObject?): Map<String, Int> = total?.objects("totalBreakdown").orEmpty().mapNotNull { b ->
            val type = b.obj("reaction")?.str("type") ?: return@mapNotNull null
            (b.int("count") ?: 0).takeIf { it > 0 }?.let { type to it }
        }.toMap()

        /** `reactions` where Twitch allows several, else the one `reaction`. */
        private fun parseMine(current: JsonObject?): Set<String> {
            val several = current?.objects("reactions").orEmpty().mapNotNull { it.str("type") }
            return (several.ifEmpty { listOfNotNull(current?.obj("reaction")?.str("type")) }).toSet()
        }
    }
}
