package app.ultraviolet.chat

import app.ultraviolet.debug.DebugLog
import app.ultraviolet.twitch.catching
import app.ultraviolet.twitch.chat.ChatEvent
import app.ultraviolet.twitch.chat.ChatLogArchive
import app.ultraviolet.twitch.chat.ChatMessage
import app.ultraviolet.twitch.chat.RecentMessages
import app.ultraviolet.twitch.orElse
import app.ultraviolet.ui.common.epochMillis
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import javax.inject.Inject

/**
 * Chat from before the channel was opened: [messages] oldest first, each with whether it was deleted since, and the
 * [notices] (subs, raids, announcements, ...) from the same time, whose own messages are among [messages] too.
 */
data class PastChat(
    val messages: List<Pair<ChatMessage, Boolean>>,
    val sources: Set<Source>,
    val failed: Boolean,
    val notices: List<ChatEvent.Notice> = emptyList(),
) {
    /** [Phone]: the app's own log; [Service]: recent-messages. */
    enum class Source { Phone, Service }
}

/**
 * One page of "Load earlier messages": [messages] oldest first (deletions applied) and, from the log service, the
 * [notices] (subs, raids, ...) between them. [done]: nothing older to be had; [failed]: the log service couldn't be
 * reached (tapping again tries again).
 */
data class EarlierChat(
    val messages: List<Pair<ChatMessage, Boolean>>,
    val done: Boolean,
    val failed: Boolean = false,
    val notices: List<ChatEvent.Notice> = emptyList(),
)

/** Where "Load earlier messages" goes on from, one per open chat: the phone's log first, then the log service. */
class EarlierCursor {
    internal var phoneDone = false
    /** The service's days with logs, newest first; null until asked. */
    internal var days: List<LocalDate>? = null
    internal var dayIndex = 0
    internal var offset = 0
    internal var archiveDone = false
    /** Whether the service was asked where chat older than the oldest shown starts on that day. */
    internal var sought = false
    /** That search so far: a tap that ran out of time leaves it for the next one to go on with. */
    internal val seek = ChatLogArchive.Seek()
    val done: Boolean get() = phoneDone && archiveDone
}

/**
 * Puts together a channel's past chat from the app's own log ([ChatLog]) and the third-party logger
 * ([RecentMessages]), as the settings allow: merged by message ID, in time order, deletions applied. Older chat,
 * page by page, comes from the phone's log and then a chat log service ([ChatLogArchive]).
 */
class ChatHistory @Inject constructor(
    private val log: ChatLog,
    private val recent: RecentMessages,
    private val archive: ChatLogArchive,
    private val settings: ChatHistorySettings,
) {
    /** The chat to show above a channel's live chat as it opens: [limit] messages, or as many as the settings say. */
    suspend fun load(channelId: String, login: String, limit: Int? = null): PastChat = coroutineScope {
        val prefs = settings.prefs.first()
        @Suppress("NAME_SHADOWING")
        val limit = limit ?: prefs.onOpen
        val local = async { if (prefs.keepLocal) log.recent(channelId, limit) else emptyList() }
        val remote = async {
            if (!prefs.loadRecent) return@async null
            catching { withTimeoutOrNull(REMOTE_TIMEOUT_MS) { recent.fetch(login, limit.coerceAtMost(RECENT_MAX)) } }.getOrNull()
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
            notices = notices(fromService.orEmpty(), merged),
        )
    }

    /**
     * The next page of chat from before [before] (epoch millis, the oldest message shown): the phone's log while it
     * has some, then the chat log service, day by day. Moves [cursor] on.
     */
    suspend fun earlier(channelId: String, login: String, before: Long, cursor: EarlierCursor): EarlierChat {
        val prefs = settings.prefs.first()
        if (!cursor.phoneDone) {
            val rows = if (prefs.keepLocal) log.before(channelId, before, PAGE) else emptyList()
            if (rows.size < PAGE) cursor.phoneDone = true
            if (rows.isNotEmpty()) return EarlierChat(rows, done = cursor.phoneDone && !prefs.loadArchive)
        }
        if (!prefs.loadArchive || cursor.archiveDone) {
            cursor.archiveDone = true
            return EarlierChat(emptyList(), done = true)
        }
        return catching {
            withTimeoutOrNull(ARCHIVE_TIMEOUT_MS) { fromArchive(prefs.archiveUrl, login, before, cursor) }
                ?: EarlierChat(emptyList(), done = false, failed = true).also {
                    DebugLog.warn(TAG, "Chat log service: no answer within ${ARCHIVE_TIMEOUT_MS / 1000} s (the next tap goes on)")
                }
        }.orElse { e ->
            DebugLog.warn(TAG, "Chat log service failed: ${e.javaClass.simpleName}")
            EarlierChat(emptyList(), done = false, failed = true)
        }
    }

    private suspend fun fromArchive(url: String, login: String, before: Long, cursor: EarlierCursor): EarlierChat {
        val days = cursor.days ?: archive.days(url, login).also { cursor.days = it }
        val beforeDay = Instant.ofEpochMilli(before).atZone(ZoneOffset.UTC).toLocalDate()
        var requests = 0
        while (requests < MAX_REQUESTS) {
            val day = days.getOrNull(cursor.dayIndex)
            if (day == null) {
                cursor.archiveDone = true
                return EarlierChat(emptyList(), done = cursor.done)
            }
            if (day > beforeDay) {
                cursor.dayIndex++
                cursor.offset = 0
                continue
            }
            if (day == beforeDay && cursor.offset == 0 && !cursor.sought) {
                // A busy day: skip the lines newer than what is shown (the phone and recent-messages had them).
                cursor.offset = archive.seekBefore(url, login, day, before, PAGE, tolerance = PAGE / 2, seek = cursor.seek)
                cursor.sought = true
            }
            requests++
            val page = archive.page(url, login, day, PAGE, cursor.offset)
            val older = merge(emptyList(), page.events).filter { ChatLog.sentAt(it.first) < before }
            // A full page: the day may have more. The service ignored the limit and sent more older lines than one
            // page shows: stay on the day (the next tap reads it again and goes on from the oldest line shown).
            // Otherwise (fewer) on to the day before.
            if (page.lineCount == PAGE) {
                cursor.offset += PAGE
            } else if (page.lineCount < PAGE || older.size <= PAGE) {
                cursor.dayIndex++
                cursor.offset = 0
            }
            if (older.isNotEmpty()) {
                if (cursor.dayIndex >= days.size) cursor.archiveDone = true
                val shown = older.takeLast(PAGE)
                return EarlierChat(shown, done = cursor.done, notices = notices(page.events, shown, before))
            }
        }
        // Only newer lines so far (a busy day): the next tap goes on from here.
        return EarlierChat(emptyList(), done = false)
    }

    /** Whether new chat should be kept on the phone. */
    suspend fun keepsLocal(): Boolean = settings.prefs.first().keepLocal

    companion object {
        /** Messages per "Load earlier messages". */
        const val PAGE = 200
        /** recent-messages keeps no more than this per channel. */
        private const val RECENT_MAX = 800
        private const val REMOTE_TIMEOUT_MS = 6_000L
        /** The service can be slow for big channels (20 s for its list of days, seconds per request). */
        private const val ARCHIVE_TIMEOUT_MS = 45_000L
        private const val TAG = "chat-history"
        /** Requests to the log service per tap at most (days without older chat are skipped). */
        private const val MAX_REQUESTS = 4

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
                    is ChatEvent.UserCleared -> byId.replaceAll { _, v -> if (v.first.userId == event.userId && event.hits(v.first.timestampMillis)) v.first to true else v }
                    else -> Unit
                }
            }
            return byId.values.sortedBy { ChatLog.sentAt(it.first) }
        }

        /** The notices of [remote], oldest first, from no earlier than the oldest of the [shown] messages and before [before]. */
        fun notices(remote: List<ChatEvent>, shown: List<Pair<ChatMessage, Boolean>>, before: Long = Long.MAX_VALUE): List<ChatEvent.Notice> {
            val from = shown.firstOrNull()?.let { ChatLog.sentAt(it.first) } ?: return emptyList()
            return remote.filterIsInstance<ChatEvent.Notice>()
                .mapNotNull { n -> epochMillis(n.info.timestamp)?.takeIf { it in from until before }?.let { it to n } }
                .sortedBy { it.first }.map { it.second }
        }
    }
}
