package app.ultraviolet.twitch.chat

import app.ultraviolet.twitch.TwitchJson
import app.ultraviolet.twitch.await
import kotlinx.serialization.Serializable
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * A channel's chat from before the app joined, from a third-party service that logs Twitch chat. Twitch itself has
 * no API for past chat messages. The default is recent-messages.robotty.de (used by Chatterino and others): it
 * keeps the last few hundred raw IRC lines of channels people use it for, and answers with them as JSON.
 *
 * The service only learns which channel is opened (and the phone's IP address), never the login.
 */
class RecentMessages(
    private val http: OkHttpClient,
    private val baseUrl: String = "https://recent-messages.robotty.de/api/v2/recent-messages/",
) {
    @Serializable
    private data class Response(val messages: List<String> = emptyList(), val error: String? = null)

    /**
     * Up to [limit] recent chat events of [login], oldest first: messages, notices (subs, raids, ...) and the
     * deletions / timeouts that came after them. Empty when the service has nothing; throws on network errors.
     */
    suspend fun fetch(login: String, limit: Int = 200): List<ChatEvent> {
        val url = (baseUrl + login.lowercase()).toHttpUrl().newBuilder()
            .addQueryParameter("limit", limit.toString())
            .addQueryParameter("hide_moderation_messages", "false")
            .build()
        val body = http.newCall(Request.Builder().url(url).build()).await().use {
            if (!it.isSuccessful) throw java.io.IOException("Recent messages: HTTP ${it.code}")
            it.body.string()
        }
        val response = TwitchJson.decodeFromString(Response.serializer(), body)
        return parse(response.messages)
    }

    companion object {
        /**
         * The service's raw IRC lines as chat events; only what belongs in the chat history. A message the service
         * knows was deleted (`rm-deleted=1`) comes with its deletion.
         */
        fun parse(lines: List<String>): List<ChatEvent> = lines.flatMap { line ->
            val message = IrcMessage.parse(line) ?: return@flatMap emptyList()
            if (message.command !in HISTORY_COMMANDS) return@flatMap emptyList()
            val event = IrcChatMapper.toEvent(message) ?: return@flatMap emptyList()
            if (event is ChatEvent.Message && message.tags["rm-deleted"] == "1") {
                listOf(event, ChatEvent.MessageDeleted(event.message.id))
            } else {
                listOf(event)
            }
        }

        private val HISTORY_COMMANDS = setOf("PRIVMSG", "USERNOTICE", "CLEARMSG", "CLEARCHAT")
    }
}
