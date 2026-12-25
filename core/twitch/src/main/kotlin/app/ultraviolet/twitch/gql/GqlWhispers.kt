package app.ultraviolet.twitch.gql

import app.ultraviolet.twitch.gqlQuery
import app.ultraviolet.twitch.bool
import app.ultraviolet.twitch.obj
import app.ultraviolet.twitch.objects
import app.ultraviolet.twitch.playback.IntegrityGrab
import app.ultraviolet.twitch.playback.PlaybackResolver
import app.ultraviolet.twitch.randomHexId
import app.ultraviolet.twitch.str
import app.ultraviolet.twitch.text.CoreText
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.put
import okhttp3.OkHttpClient
import java.time.Instant

/** A whisper from Twitch's history. */
data class HistoryWhisper(val id: String, val fromId: String, val text: String, val sentAtMs: Long)

/** One of the user's whisper conversations on Twitch. */
data class HistoryThread(
    val otherId: String,
    val otherLogin: String,
    val otherName: String,
    /** Its newest whispers, oldest first. */
    val whispers: List<HistoryWhisper>,
    /** Where the next (older) page of [whispers] starts; null when there are no older ones. */
    val olderCursor: String?,
)

/** A page of whispers, oldest first, and where the next (older) page starts (null at the beginning). */
data class HistoryPage(val whispers: List<HistoryWhisper>, val olderCursor: String?)

/** How a whisper history request went. */
sealed interface WhisperHistoryResult<out T> {
    /** [viewerId] is the account the web login belongs to. */
    data class Ok<T>(val viewerId: String, val value: T) : WhisperHistoryResult<T>
    data object NoWebLogin : WhisperHistoryResult<Nothing>
    data object WebLoginRejected : WhisperHistoryResult<Nothing>
    /** Twitch wanted a `Client-Integrity` token (it does for every page after the first). */
    data object NeedsIntegrity : WhisperHistoryResult<Nothing>
    data class Failed(val reason: String) : WhisperHistoryResult<Nothing>
}

/**
 * The user's whisper history as twitch.tv shows it in its inbox. Helix can only send whispers and EventSub only
 * delivers new ones, so the history comes from Twitch's website GraphQL API (`currentUser.whisperThreads`,
 * `whisperThread(id).messages`), sent with the twitch.tv web login (WebLoginStore) and the website's client ID.
 * Unofficial: Twitch can change it at any time. Never throws.
 *
 * Shape as used by other open-source Twitch clients (Dec 2026): connections take `first` (1 to 100) and `after`,
 * edges come newest first, a message has `id`, `sentAt` (RFC 3339), `deletedAt`, `from { id }` and
 * `content { content }`. A thread's ID is the two user IDs, smaller first, joined by `_`. The first page of either
 * list needs only the web login; later pages (with a cursor) also need an integrity token ([withIntegrity]).
 */
class GqlWhispers(
    private val http: OkHttpClient,
    private val webToken: () -> String?,
    private val gqlUrl: String = "https://gql.twitch.tv/gql",
    private val clientId: String = PlaybackResolver.WEB_PLAYER_CLIENT_ID,
    private val deviceId: String = randomHexId(),
    private val integrity: () -> IntegrityToken? = { null },
    private val integrityGrab: IntegrityGrab? = null,
) {
    /** The newest [count] conversations, each with its newest [perThread] whispers. */
    suspend fun threads(count: Int = 50, perThread: Int = 20): WhisperHistoryResult<List<HistoryThread>> =
        send(THREADS, cursor = null, {
            put("first", count.coerceIn(1, 100))
            put("messages", perThread.coerceIn(1, 100))
        }) { viewer, data -> parseThreads(viewer, data) }

    /** [count] whispers of the conversation with [otherId], before [cursor] (the newest ones when null). */
    suspend fun messages(viewerId: String, otherId: String, cursor: String? = null, count: Int = 100): WhisperHistoryResult<HistoryPage> =
        send(MESSAGES, cursor, {
            put("id", threadId(viewerId, otherId))
            put("first", count.coerceIn(1, 100))
        }) { _, data -> parsePage(data.obj("whisperThread")?.obj("messages")) }

    private suspend fun <T> send(
        query: String,
        cursor: String?,
        vars: JsonObjectBuilder.() -> Unit,
        read: (viewerId: String, data: JsonObject) -> T,
    ): WhisperHistoryResult<T> {
        val token = webToken()?.takeIf { it.isNotBlank() } ?: return WhisperHistoryResult.NoWebLogin
        val body = gqlQuery(query) {
            vars()
            if (cursor != null) put("cursor", cursor)
        }
        return when (val answer = http.signedGql(gqlUrl, clientId, body, token, deviceId, integrity(), integrityGrab)) {
            SignedAnswer.LoginRejected -> WhisperHistoryResult.WebLoginRejected
            SignedAnswer.NeedsIntegrity -> WhisperHistoryResult.NeedsIntegrity
            is SignedAnswer.Failed -> WhisperHistoryResult.Failed(answer.reason)
            is SignedAnswer.Data -> {
                val data = answer.data ?: return WhisperHistoryResult.Failed(CoreText.NO_DATA())
                val viewer = data.obj("currentUser")?.str("id") ?: return WhisperHistoryResult.WebLoginRejected
                WhisperHistoryResult.Ok(viewer, read(viewer, data))
            }
        }
    }

    internal companion object {
        private const val MESSAGE_FIELDS = "id sentAt deletedAt from { id } content { content }"

        val THREADS = """
            query UvWhisperThreads(${'$'}first: Int!, ${'$'}cursor: Cursor, ${'$'}messages: Int!) {
              currentUser {
                id
                whisperThreads(first: ${'$'}first, after: ${'$'}cursor) {
                  edges { node {
                    id
                    participants { id login displayName }
                    messages(first: ${'$'}messages) { pageInfo { hasNextPage } edges { cursor node { $MESSAGE_FIELDS } } }
                  } }
                }
              }
            }
        """.trimIndent()

        val MESSAGES = """
            query UvWhisperMessages(${'$'}id: ID!, ${'$'}first: Int!, ${'$'}cursor: Cursor) {
              currentUser { id }
              whisperThread(id: ${'$'}id) {
                messages(first: ${'$'}first, after: ${'$'}cursor) { pageInfo { hasNextPage } edges { cursor node { $MESSAGE_FIELDS } } }
              }
            }
        """.trimIndent()

        /** Twitch's ID for the conversation of two users: the smaller ID (as a number) first. */
        fun threadId(a: String, b: String): String {
            val na = a.toLongOrNull()
            val nb = b.toLongOrNull()
            val aFirst = if (na != null && nb != null) na <= nb else a <= b
            return if (aFirst) "${a}_$b" else "${b}_$a"
        }

        fun parseThreads(viewerId: String, data: JsonObject): List<HistoryThread> =
            data.obj("currentUser")?.obj("whisperThreads")?.objects("edges").orEmpty().mapNotNull { edge ->
                val node = edge.obj("node") ?: return@mapNotNull null
                val other = node.objects("participants").firstOrNull { it.str("id") != null && it.str("id") != viewerId } ?: return@mapNotNull null
                val page = parsePage(node.obj("messages"))
                val login = other.str("login").orEmpty()
                HistoryThread(
                    otherId = other.str("id")!!,
                    otherLogin = login,
                    otherName = other.str("displayName")?.ifBlank { null } ?: login,
                    whispers = page.whispers,
                    olderCursor = page.olderCursor,
                )
            }

        /** A `messages` connection (newest first) as a page, oldest first; deleted whispers are left out. Null: an empty page. */
        fun parsePage(connection: JsonObject?): HistoryPage {
            val edges = connection?.objects("edges").orEmpty()
            val whispers = edges.mapNotNull { it.obj("node") }.mapNotNull { m ->
                if (m.str("deletedAt") != null) return@mapNotNull null
                val at = m.str("sentAt")?.let { runCatching { Instant.parse(it).toEpochMilli() }.getOrNull() } ?: return@mapNotNull null
                HistoryWhisper(
                    id = m.str("id").orEmpty(),
                    fromId = m.obj("from")?.str("id") ?: return@mapNotNull null,
                    text = m.obj("content")?.str("content") ?: return@mapNotNull null,
                    sentAtMs = at,
                )
            }.reversed()
            val more = connection?.obj("pageInfo")?.bool("hasNextPage") == true
            return HistoryPage(whispers, edges.lastOrNull()?.str("cursor")?.takeIf { more && it.isNotEmpty() })
        }
    }
}
