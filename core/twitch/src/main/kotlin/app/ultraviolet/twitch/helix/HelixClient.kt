package app.ultraviolet.twitch.helix

import app.ultraviolet.twitch.TwitchApiException
import app.ultraviolet.twitch.TwitchJson
import app.ultraviolet.twitch.answer
import app.ultraviolet.twitch.auth.TokenProvider
import app.ultraviolet.twitch.parsing
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okio.BufferedSink

/**
 * The official Twitch API (Helix): https://dev.twitch.tv/docs/api/reference
 *
 * Every call sends the user's token from [tokens]; a 401 refreshes it once and retries.
 */
class HelixClient(
    private val http: OkHttpClient,
    private val clientId: String,
    private val tokens: TokenProvider,
    baseUrl: String = "https://api.twitch.tv/helix",
) {
    private val base: HttpUrl = baseUrl.trimEnd('/').toHttpUrl()

    // ---- Users & channels --------------------------------------------------------------------------------------

    /** The logged-in user when both lists are empty; otherwise those users (up to 100 in total). */
    suspend fun getUsers(ids: List<String> = emptyList(), logins: List<String> = emptyList()): List<User> =
        get<HelixData<User>>("users") {
            ids.forEach { addQueryParameter("id", it) }
            logins.forEach { addQueryParameter("login", it) }
        }.data

    suspend fun searchChannels(query: String, liveOnly: Boolean = false, first: Int = 20): List<ChannelSearchResult> =
        get<HelixData<ChannelSearchResult>>("search/channels") {
            addQueryParameter("query", query)
            addQueryParameter("live_only", liveOnly.toString())
            addQueryParameter("first", first.toString())
        }.data

    // ---- Streams -----------------------------------------------------------------------------------------------

    /** Every live stream of the channels [userId] follows, most viewers first. */
    suspend fun getAllFollowedStreams(userId: String): List<Stream> = allPages(1000, Stream::id) { cursor ->
        get("streams/followed") {
            addQueryParameter("user_id", userId)
            page(cursor)
        }
    }

    /** The live streams among these channels; offline channels are simply missing from the result. */
    suspend fun getStreams(userLogins: List<String> = emptyList(), userIds: List<String> = emptyList()): List<Stream> =
        get<HelixPage<Stream>>("streams") {
            userLogins.forEach { addQueryParameter("user_login", it) }
            userIds.forEach { addQueryParameter("user_id", it) }
            addQueryParameter("first", "100") // Twitch's default page is 20: more live ones would be missing
        }.data

    /** Live streams across Twitch, most viewers first. */
    suspend fun getTopStreams(after: String? = null): HelixPage<Stream> =
        get("streams") { page(after, first = 50) }

    // ---- Chat --------------------------------------------------------------------------------------------------

    suspend fun getGlobalBadges(): List<BadgeSet> = get<HelixData<BadgeSet>>("chat/badges/global").data

    suspend fun getChannelBadges(broadcasterId: String): List<BadgeSet> =
        get<HelixData<BadgeSet>>("chat/badges") { addQueryParameter("broadcaster_id", broadcasterId) }.data

    /** Cheers (Bits emotes): Twitch's global ones, plus [broadcasterId]'s own when given. */
    suspend fun getCheermotes(broadcasterId: String? = null): List<Cheermote> =
        get<HelixData<Cheermote>>("bits/cheermotes") { broadcasterId?.let { addQueryParameter("broadcaster_id", it) } }.data

    suspend fun sendChatMessage(
        broadcasterId: String,
        senderId: String,
        message: String,
        replyParentMessageId: String? = null,
    ): SentChatMessage {
        val body = buildJsonObject {
            put("broadcaster_id", broadcasterId)
            put("sender_id", senderId)
            put("message", message)
            replyParentMessageId?.let { put("reply_parent_message_id", it) }
        }
        return send<HelixData<SentChatMessage>>("POST", "chat/messages", body.toBody().once()).data.first()
    }

    // ---- EventSub ----------------------------------------------------------------------------------------------

    /** Subscribes the WebSocket session [sessionId] to an event. Throws [TwitchApiException] (409 = exists). */
    suspend fun createWebSocketSubscription(
        type: String,
        version: String,
        condition: Map<String, String>,
        sessionId: String,
    ): EventSubSubscription {
        val body = buildJsonObject {
            put("type", type)
            put("version", version)
            putJsonObject("condition") { condition.forEach { (k, v) -> put(k, v) } }
            putJsonObject("transport") {
                put("method", "websocket")
                put("session_id", sessionId)
            }
        }
        return send<HelixData<EventSubSubscription>>("POST", "eventsub/subscriptions", body.toBody()).data.first()
    }

    /** This app's EventSub subscriptions for the user ([status] e.g. "enabled"; first page, up to 100). */
    suspend fun getEventSubSubscriptions(status: String? = null): List<EventSubSubscription> =
        get<HelixPage<EventSubSubscription>>("eventsub/subscriptions") {
            status?.let { addQueryParameter("status", it) }
        }.data

    suspend fun deleteSubscription(id: String) {
        sendRaw("DELETE", "eventsub/subscriptions", null) { addQueryParameter("id", id) }
    }

    // ---- Plumbing ----------------------------------------------------------------------------------------------
    // Internal (not private) so feature areas can add endpoints as extension functions in their own files
    // (helix/HelixModeration.kt, helix/HelixStreamManager.kt, ...) without all editing this one.

    @PublishedApi internal suspend inline fun <reified T> get(path: String, noinline query: HttpUrl.Builder.() -> Unit = {}): T =
        send("GET", path, null, query)

    @PublishedApi internal suspend inline fun <reified T> send(
        method: String,
        path: String,
        body: RequestBody?,
        noinline query: HttpUrl.Builder.() -> Unit = {},
    ): T {
        val text = sendRaw(method, path, body, query)
        return parsing { TwitchJson.decodeFromString<T>(text) }
    }

    @PublishedApi internal suspend fun sendRaw(
        method: String,
        path: String,
        body: RequestBody?,
        query: HttpUrl.Builder.() -> Unit,
    ): String {
        val url = base.newBuilder().addPathSegments(path).apply(query).build()
        suspend fun ask(token: String) = http.answer(
            Request.Builder().url(url)
                .header("Client-Id", clientId)
                .header("Authorization", "Bearer $token")
                .method(method, body)
                .build(),
        )
        val token = tokens.accessToken() ?: throw TwitchApiException(401, "Not logged in")
        var answer = ask(token)
        if (answer.first == 401) {
            answer = ask(tokens.refreshAfterRejection(token) ?: throw TwitchApiException(401, errorText(answer.second)))
        }
        val (code, text) = answer
        if (code !in 200..299) throw TwitchApiException(code, errorText(text))
        return text.ifEmpty { "{}" }
    }

    private fun errorText(json: String): String =
        runCatching { TwitchJson.decodeFromString<HelixError>(json).message }.getOrNull()?.takeIf { it.isNotEmpty() }
            ?: json.take(200)

    internal fun JsonObject.toBody(): RequestBody = toString().toRequestBody(JSON)

    /**
     * This body for what people read, such as a chat message: OkHttp must not send it again by itself. It does so when a
     * connection breaks off before the answer, though Twitch may have the message already, and it then shows up twice.
     */
    internal fun RequestBody.once(): RequestBody {
        val body = this
        return object : RequestBody() {
            override fun contentType() = body.contentType()
            override fun contentLength() = body.contentLength()
            override fun writeTo(sink: BufferedSink) = body.writeTo(sink)
            override fun isOneShot() = true
        }
    }

    @Serializable
    private data class HelixError(val message: String = "")
}

private val JSON = "application/json".toMediaType()

// Requests that carry everything in the query string still need a body for POST, PUT and PATCH (OkHttp insists).

/** No body at all. */
internal val EMPTY_REQUEST: RequestBody = ByteArray(0).toRequestBody(null)

/** `{}`, for the endpoints that have always been sent that. */
internal val EMPTY_JSON: RequestBody = "{}".toRequestBody(JSON)

/** One page of a list: its size and where it starts (null: at the beginning). */
internal fun HttpUrl.Builder.page(after: String?, first: Int = 100) {
    addQueryParameter("first", first.coerceIn(1, 100).toString())
    after?.let { addQueryParameter("after", it) }
}

/** Whose channel a moderation call is about, and who makes it. */
internal fun HttpUrl.Builder.ids(broadcasterId: String, moderatorId: String) {
    addQueryParameter("broadcaster_id", broadcasterId)
    addQueryParameter("moderator_id", moderatorId)
}
