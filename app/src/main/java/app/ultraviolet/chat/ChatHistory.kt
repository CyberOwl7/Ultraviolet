package app.ultraviolet.chat

import app.ultraviolet.twitch.catching
import app.ultraviolet.twitch.chat.ChatEvent
import app.ultraviolet.twitch.chat.ChatMessage
import app.ultraviolet.twitch.chat.RecentMessages
import app.ultraviolet.twitch.orElse
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import javax.inject.Inject

/** Chat from before the channel was opened: [messages] oldest first, each with whether it was deleted since. */
data class PastChat(val messages: List<Pair<ChatMessage, Boolean>>, val sources: Set<Source>, val failed: Boolean) {
    enum class Source { Phone, Service }
}

/**
 * Puts together a channel's past chat from the app's own log ([ChatLog]) and the third-party logger
 * ([RecentMessages]), as the settings allow: merged by message ID, in time order, deletions applied.
 */
class ChatHistory @Inject constructor(
    private val log: ChatLog,
    private val recent: RecentMessages,
    private val settings: ChatHistorySettings,
) {
    suspend fun load(channelId: String, login: String, limit: Int = LIMIT): PastChat = coroutineScope {
        val prefs = settings.prefs.first()
        val local = async { if (prefs.keepLocal) log.recent(channelId, limit) else emptyList() }
        val remote = async {
            if (!prefs.loadRecent) return@async null
            catching {
                withTimeoutOrNull(REMOTE_TIMEOUT_MS) { recent.fetch(login, limit) }
            }.orElse { _ ->
                null
            }
        }
        val fromPhone = local.await()
        val fromService = remote.await()
        val merged = merge(fromPhone, fromService.orEmpty()).takeLast(limit)
        PastChat(
            merged,
            buildSet {
                if (fromPhone.isNotEmpty()) add(PastChat.Source.Phone)
                if (!fromService.isNullOrEmpty()) add(PastChat.Source.Service)
            },
            failed = prefs.loadRecent && fromService == null,
        )
    }

    /** Whether new chat should be kept on the phone. */
    suspend fun keepsLocal(): Boolean = settings.prefs.first().keepLocal

    companion object {
        const val LIMIT = 150
        private const val REMOTE_TIMEOUT_MS = 6_000L

        /**
         * The phone's messages and the service's events as one list, oldest first. The same message from both
         * appears once; deletions, timeouts and clears from the service mark the messages they hit.
         */
        fun merge(local: List<Pair<ChatMessage, Boolean>>, remote: List<ChatEvent>): List<Pair<ChatMessage, Boolean>> {
            val byId = LinkedHashMap<String, Pair<ChatMessage, Boolean>>()
            local.forEach { byId[it.first.id] = it }
            for (event in remote) {
                when (event) {
                    is ChatEvent.Message -> byId.putIfAbsent(event.message.id, event.message to false)
                    is ChatEvent.Notice -> event.userMessage?.let { byId.putIfAbsent(it.id, it to false) }
                    is ChatEvent.MessageDeleted -> byId[event.messageId]?.let { byId[event.messageId] = it.first to true }
                    is ChatEvent.UserCleared -> byId.replaceAll { _, v -> if (v.first.userId == event.userId) v.first to true else v }
                    else -> Unit
                }
            }
            return byId.values.sortedBy { ChatLog.sentAt(it.first) }
        }
    }
}
