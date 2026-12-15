package app.ultraviolet.twitch.helix

import app.ultraviolet.twitch.TwitchApiException
import app.ultraviolet.twitch.TwitchJson
import app.ultraviolet.twitch.auth.TokenProvider
import app.ultraviolet.twitch.await
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerialName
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

    /** Channels where [userId] is a moderator. */
    suspend fun getModeratedChannels(userId: String, after: String? = null): HelixPage<ModeratedChannel> =
        get("moderation/channels") {
            addQueryParameter("user_id", userId)
            addQueryParameter("first", "100")
            after?.let { addQueryParameter("after", it) }
        }

    // ---- Streams -----------------------------------------------------------------------------------------------

    /** Live streams of channels [userId] follows, most viewers first. */
    suspend fun getFollowedStreams(userId: String, after: String? = null): HelixPage<Stream> =
        get("streams/followed") {
            addQueryParameter("user_id", userId)
            addQueryParameter("first", "100")
            after?.let { addQueryParameter("after", it) }
        }

    /** All live followed streams (follows every page). */
    suspend fun getAllFollowedStreams(userId: String): List<Stream> = allPages(1000) { getFollowedStreams(userId, it) }

    /** The live streams among these channels; offline channels are simply missing from the result. */
    suspend fun getStreams(userLogins: List<String> = emptyList(), userIds: List<String> = emptyList()): List<Stream> =
        get<HelixPage<Stream>>("streams") {
            userLogins.forEach { addQueryParameter("user_login", it) }
            userIds.forEach { addQueryParameter("user_id", it) }
            addQueryParameter("first", "100") // Twitch's default page is 20: more live ones would be missing
        }.data

    /** Live streams across Twitch, most viewers first. */
    suspend fun getTopStreams(after: String? = null): HelixPage<Stream> =
        get("streams") {
            addQueryParameter("first", "50")
            after?.let { addQueryParameter("after", it) }
        }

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
        return send<HelixData<SentChatMessage>>("POST", "chat/messages", body.toBody()).data.first()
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
        TwitchJson.decodeFromString(sendRaw("GET", path, null, query))

    @PublishedApi internal suspend inline fun <reified T> send(method: String, path: String, body: RequestBody?): T =
        TwitchJson.decodeFromString(sendRaw(method, path, body) {})

    @PublishedApi internal suspend fun sendRaw(
        method: String,
        path: String,
        body: RequestBody?,
        query: HttpUrl.Builder.() -> Unit,
    ): String {
        val url = base.newBuilder().addPathSegments(path).apply(query).build()
        var token = tokens.accessToken() ?: throw TwitchApiException(401, "Not logged in")
        repeat(2) { attempt ->
            val request = Request.Builder().url(url)
                .header("Client-Id", clientId)
                .header("Authorization", "Bearer $token")
                .method(method, body)
                .build()
            val response = http.newCall(request).await()
            val text = response.use { it.body.string() }
            if (response.isSuccessful) return text.ifEmpty { "{}" }
            if (response.code == 401 && attempt == 0) {
                token = tokens.refreshAfterRejection(token) ?: throw TwitchApiException(401, errorText(text))
            } else {
                throw TwitchApiException(response.code, errorText(text))
            }
        }
        error("unreachable")
    }

    private fun errorText(json: String): String =
        runCatching { TwitchJson.decodeFromString<HelixError>(json).message }.getOrNull()?.takeIf { it.isNotEmpty() }
            ?: json.take(200)

    internal fun JsonObject.toBody(): RequestBody = toString().toRequestBody(JSON)

    @Serializable
    private data class HelixError(val error: String = "", val status: Int = 0, @SerialName("message") val message: String = "")

    private companion object {
        val JSON = "application/json".toMediaType()
    }
}
