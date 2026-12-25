package app.ultraviolet.mod

import app.ultraviolet.di.AppScope
import app.ultraviolet.mod.db.LoggedModEvent
import app.ultraviolet.mod.db.ModDao
import app.ultraviolet.mod.db.ModNote
import app.ultraviolet.mod.db.StoredMessage
import app.ultraviolet.twitch.catching
import app.ultraviolet.twitch.chat.ChatMessage
import app.ultraviolet.twitch.moderation.ModEvent
import app.ultraviolet.twitch.moderation.ModLog
import app.ultraviolet.twitch.moderation.ModLogEntry
import app.ultraviolet.twitch.moderation.ModLogKind
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.launch
import java.time.Instant
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.abs

/**
 * Local chat history of moderated channels, their mod log and private mod notes. Messages are kept [RETENTION_DAYS] days and
 * at most [MAX_MESSAGES] in total (oldest go first), so the database stays around 50 MB at worst.
 */
@Singleton
class ModHistory @Inject constructor(
    private val dao: ModDao,
    private val notesCopy: ModNotesCopy,
    @AppScope private val scope: CoroutineScope,
) {
    @Volatile private var lastPrune = 0L

    /** Writes, done one after the other in the order asked for: a deletion must not overtake the message it is for. */
    private val writes = Channel<suspend () -> Unit>(Channel.UNLIMITED)

    init {
        scope.launch { for (write in writes) catching { write() } }
    }

    /** Stores a batch of messages (writes are batched by the caller: busy chats send dozens per second). */
    fun record(messages: List<ChatMessage>) {
        if (messages.isEmpty()) return
        val rows = messages.map {
            StoredMessage(
                id = it.id,
                channelId = it.channelId,
                userId = it.userId,
                login = it.login,
                displayName = it.displayName,
                text = it.text,
                sentAt = sentAt(it),
            )
        }
        writes.trySend {
            runCatching { dao.insertMessages(rows) }
            pruneNowAndThen(newest = rows.maxOf { it.sentAt })
        }
    }

    /**
     * Stores chat from before it was listened to, each message with whether it was deleted since. Those already here only
     * learn of their deletion.
     */
    fun recordPast(messages: List<Pair<ChatMessage, Boolean>>) {
        val usable = messages.filter { it.first.id.isNotEmpty() }
        record(usable.map { it.first })
        val deleted = usable.filter { it.second }.map { it.first.id }
        if (deleted.isNotEmpty()) writes.trySend { deleted.chunked(SQL_CHUNK).forEach { dao.markDeleted(it) } }
    }

    fun markDeleted(messageId: String) {
        writes.trySend { dao.markDeleted(messageId) }
    }

    /** A ban, timeout or "clear user" removes the user's visible messages; mark the recent ones. */
    fun markUserCleared(channelId: String, userId: String) {
        val since = System.currentTimeMillis() - CLEAR_WINDOW_MS
        writes.trySend { dao.markUserDeleted(channelId, userId, since) }
    }

    /** All of [channelId]'s chat was cleared, just now. */
    fun markChatCleared(channelId: String) {
        val now = System.currentTimeMillis()
        writes.trySend { dao.markAllDeleted(channelId, now - CLEAR_WINDOW_MS, now) }
    }

    fun recentMessages(channelId: String, userId: String, limit: Int = 100): Flow<List<StoredMessage>> =
        dao.recentMessages(channelId, userId, limit)

    /** The newest messages of [channelId]; with [text], those that have it or whose writer's name does. */
    fun messages(channelId: String, text: String, limit: Int): Flow<List<StoredMessage>> {
        val wanted = text.trim()
        if (wanted.isEmpty()) return dao.latest(channelId, limit)
        return dao.search(channelId, "%" + wanted.replace(LIKE_SIGNS) { "\\" + it.value } + "%", limit)
    }

    /** The newest messages of [channelId] that a moderator, a ban or timeout, or their writer removed. */
    fun deletedMessages(channelId: String, limit: Int): Flow<List<StoredMessage>> = dao.deleted(channelId, limit)

    // ---- The mod log ---------------------------------------------------------------------------------------------

    /** Keeps [e] if it is one for the mod log; the same event again changes nothing. */
    fun recordEvent(e: ModEvent) {
        // A restricted user's message never gets to chat, so this is the only place it can be kept from.
        if (e is ModEvent.SuspiciousMessage && e.messageId.isNotEmpty()) {
            val at = runCatching { Instant.parse(e.timestamp).toEpochMilli() }.getOrElse { System.currentTimeMillis() }
            writes.trySend { dao.insertMessages(listOf(StoredMessage(e.messageId, e.channelId, e.user.id, e.user.login, e.user.display, e.text, at))) }
        }
        val entry = ModLog.entry(e) ?: return
        writes.trySend {
            dao.addLog(LoggedModEvent(entry.id, e.channelId, entry.atMillis, entry.kind.name, entry.targetId, ModLog.encode(e)))
            pruneNowAndThen(newest = entry.atMillis)
        }
    }

    /** [channelId]'s mod log as far as this phone listened, newest first. */
    fun log(channelId: String, limit: Int): Flow<List<ModLogEntry>> = dao.log(channelId, limit).map(::entries)

    /** What of it is about [userId]. */
    fun logOf(channelId: String, userId: String, limit: Int): Flow<List<ModLogEntry>> = dao.logOf(channelId, userId, limit).map(::entries)

    private fun entries(rows: List<LoggedModEvent>): List<ModLogEntry> = rows.mapNotNull { r ->
        val kind = ModLogKind.entries.firstOrNull { it.name == r.kind } ?: ModLogKind.Channel
        ModLog.decode(r.json)?.let { ModLogEntry(r.id, r.at, kind, r.targetId, it) }
    }

    fun messageCount(channelId: String, userId: String): Flow<Int> = dao.messageCount(channelId, userId)

    /** Of [userIds], those who wrote in [channelId] before [before] (epoch millis). */
    suspend fun knownChatters(channelId: String, userIds: List<String>, before: Long): Set<String> =
        userIds.chunked(SQL_CHUNK).flatMap { dao.knownChatters(channelId, it, before) }.toSet()

    /**
     * How far back the stored history of [channelId] reaches, in milliseconds (0 when empty). "First-time
     * chatter" only means something once this covers a while: in a channel just opened, everyone is new.
     */
    suspend fun coverageMillis(channelId: String): Long =
        runCatching { dao.oldestMessageAt(channelId) }.getOrNull()?.let { System.currentTimeMillis() - it } ?: 0L

    fun notes(channelId: String, userId: String): Flow<List<ModNote>> =
        dao.notes(channelId, userId).onStart { catching { notesCopy.putBack() } }

    suspend fun addNote(channelId: String, userId: String, login: String, text: String) =
        dao.addNote(ModNote(channelId = channelId, userId = userId, userLogin = login, text = text.trim(), createdAt = System.currentTimeMillis()))

    suspend fun deleteNote(id: Long) = dao.deleteNote(id)

    /**
     * By Twitch's clock too ([newest]: when the message just stored was sent), whichever is earlier: a phone whose date
     * jumps ahead would otherwise drop the whole history at once.
     */
    private suspend fun pruneNowAndThen(newest: Long) {
        val now = System.currentTimeMillis()
        if (abs(now - lastPrune) < PRUNE_EVERY_MS) return
        lastPrune = now
        runCatching {
            dao.deleteOlderThan(minOf(now, newest) - RETENTION_DAYS * DAY_MS)
            dao.trimTo(MAX_MESSAGES)
            dao.deleteLogOlderThan(minOf(now, newest) - LOG_DAYS * DAY_MS)
            dao.trimLogTo(MAX_LOG)
        }
    }

    companion object {
        const val RETENTION_DAYS = 14L
        const val MAX_MESSAGES = 200_000
        /** The mod log is small, and asked about later than a message is. */
        const val LOG_DAYS = 60L
        const val MAX_LOG = 20_000
        private const val DAY_MS = 24 * 3600 * 1000L
        private const val PRUNE_EVERY_MS = 30 * 60 * 1000L
        private const val CLEAR_WINDOW_MS = 6 * 3600 * 1000L
        /** What LIKE reads as more than itself. */
        private val LIKE_SIGNS = Regex("[\\\\%_]")
        /** SQLite allows 999 bound parameters in older versions. */
        private const val SQL_CHUNK = 500

        /** When the message was sent; EventSub's message timestamp, or now if it can't be read. */
        fun sentAt(m: ChatMessage): Long =
            runCatching { Instant.parse(m.timestamp).toEpochMilli() }.getOrElse { System.currentTimeMillis() }
    }
}
