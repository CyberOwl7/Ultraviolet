package app.ultraviolet.chat

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import app.ultraviolet.di.AppScope
import app.ultraviolet.twitch.catching
import app.ultraviolet.twitch.chat.ChatMessage
import app.ultraviolet.twitch.chat.Fragment
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.abs

/** One chat message as kept on the phone: the message itself as compact JSON (see [StoredChat]). */
@Entity(tableName = "chat_log", indices = [Index("channelId", "sentAt"), Index("sentAt"), Index("channelId", "userId", "sentAt")])
data class LoggedMessage(
    @PrimaryKey val id: String,
    val channelId: String,
    val sentAt: Long,
    val deleted: Boolean = false,
    val json: String,
    /** The sender, so the user card can list someone's messages in a channel. */
    val userId: String = "",
)

@Dao
interface ChatLogDao {
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(rows: List<LoggedMessage>)

    @Query("SELECT * FROM (SELECT * FROM chat_log WHERE channelId = :channelId ORDER BY sentAt DESC LIMIT :limit) ORDER BY sentAt")
    suspend fun recent(channelId: String, limit: Int): List<LoggedMessage>

    @Query("SELECT * FROM (SELECT * FROM chat_log WHERE channelId = :channelId AND sentAt < :before ORDER BY sentAt DESC LIMIT :limit) ORDER BY sentAt")
    suspend fun before(channelId: String, before: Long, limit: Int): List<LoggedMessage>

    @Query("SELECT * FROM chat_log WHERE channelId = :channelId AND userId = :userId ORDER BY sentAt DESC LIMIT :limit")
    suspend fun byUser(channelId: String, userId: String, limit: Int): List<LoggedMessage>

    @Query("SELECT COUNT(*) FROM chat_log WHERE channelId = :channelId AND userId = :userId")
    suspend fun countByUser(channelId: String, userId: String): Int

    @Query("UPDATE chat_log SET deleted = 1 WHERE id = :id")
    suspend fun markDeleted(id: String)

    @Query("UPDATE chat_log SET deleted = 1 WHERE channelId = :channelId AND userId = :userId AND sentAt BETWEEN :since AND :until")
    suspend fun markUserDeleted(channelId: String, userId: String, since: Long, until: Long)

    @Query("UPDATE chat_log SET deleted = 1 WHERE channelId = :channelId AND sentAt >= :since")
    suspend fun markAllDeleted(channelId: String, since: Long)

    @Query("DELETE FROM chat_log WHERE sentAt < :before")
    suspend fun deleteOlderThan(before: Long)

    @Query(
        "DELETE FROM chat_log WHERE id IN " +
            "(SELECT id FROM chat_log WHERE channelId = :channelId ORDER BY sentAt DESC LIMIT -1 OFFSET :keep)",
    )
    suspend fun trimChannel(channelId: String, keep: Int)

    @Query("DELETE FROM chat_log WHERE id IN (SELECT id FROM chat_log ORDER BY sentAt DESC LIMIT -1 OFFSET :keep)")
    suspend fun trimTo(keep: Int)

    @Query("SELECT COUNT(*) FROM chat_log")
    suspend fun count(): Int

    @Query("DELETE FROM chat_log")
    suspend fun clear()
}

@Database(entities = [LoggedMessage::class], version = 2, exportSchema = false)
abstract class ChatLogDatabase : RoomDatabase() {
    abstract fun dao(): ChatLogDao
}

/**
 * The app's own record of the chat it showed, so a channel opens with its last messages instead of an empty chat
 * (Twitch keeps no chat history for apps). On the phone only; at most [PER_CHANNEL] messages per channel,
 * [MAX_TOTAL] in all, for as many days as Settings › Chat history says (30 by default). Separate from the moderation
 * history (ModHistory), which keeps text only for the user card, in channels the user moderates.
 */
@Singleton
class ChatLog @Inject constructor(
    @ApplicationContext context: Context,
    @AppScope private val scope: CoroutineScope,
    private val settings: ChatHistorySettings,
) {
    private val dao by lazy {
        Room.databaseBuilder(context, ChatLogDatabase::class.java, "chat_log.db")
            // A cache of what chat showed: on a schema change, starting over is fine.
            .fallbackToDestructiveMigration(dropAllTables = true)
            .build()
            .dao()
    }
    @Volatile private var lastPrune = 0L

    /** Writes, done one after the other in the order asked for: a deletion must not overtake the message it is for. */
    private val writes = Channel<suspend () -> Unit>(Channel.UNLIMITED)

    init {
        scope.launch { for (write in writes) catching { write() } }
    }

    /** Keeps [messages] (written in batches by the caller). */
    fun record(messages: List<ChatMessage>) {
        if (messages.isEmpty()) return
        writes.trySend {
            // Encoded here, off the caller's (main) thread.
            val rows = messages.filter { it.id.isNotEmpty() }.map {
                LoggedMessage(it.id, it.channelId, sentAt(it), json = json.encodeToString(StoredChat.serializer(), StoredChat.of(it)), userId = it.userId)
            }
            runCatching { dao.insert(rows) }
            prune(rows)
        }
    }

    fun markDeleted(messageId: String) {
        writes.trySend { dao.markDeleted(messageId) }
    }

    /**
     * A ban, timeout or "clear user" in [channelId]: [userId]'s recent messages count as deleted. [atMillis]: when
     * it was, if not just now: what they sent since then stays.
     */
    fun markUserCleared(channelId: String, userId: String, atMillis: Long? = null) {
        val since = (atMillis ?: System.currentTimeMillis()) - CLEAR_WINDOW_MS
        writes.trySend { dao.markUserDeleted(channelId, userId, since, until = atMillis ?: Long.MAX_VALUE) }
    }

    /** A moderator cleared [channelId]'s chat: its recent messages count as deleted. */
    fun markChatCleared(channelId: String) {
        val since = System.currentTimeMillis() - CLEAR_WINDOW_MS
        writes.trySend { dao.markAllDeleted(channelId, since) }
    }

    /** The last [limit] messages kept for [channelId], oldest first, with whether each was deleted. */
    suspend fun recent(channelId: String, limit: Int): List<Pair<ChatMessage, Boolean>> =
        decode(runCatching { dao.recent(channelId, limit) }.getOrDefault(emptyList()))

    /** The [limit] messages kept for [channelId] from before [before] (epoch millis), oldest first. */
    suspend fun before(channelId: String, before: Long, limit: Int): List<Pair<ChatMessage, Boolean>> =
        decode(runCatching { dao.before(channelId, before, limit) }.getOrDefault(emptyList()))

    /** [userId]'s last [limit] messages kept for [channelId], newest first, with whether each was deleted. */
    suspend fun byUser(channelId: String, userId: String, limit: Int): List<Pair<ChatMessage, Boolean>> =
        decode(runCatching { dao.byUser(channelId, userId, limit) }.getOrDefault(emptyList()))

    /** Rows as messages with whether each was deleted; rows that no longer read are left out. Off the caller's (main) thread. */
    private suspend fun decode(rows: List<LoggedMessage>): List<Pair<ChatMessage, Boolean>> = withContext(Dispatchers.Default) {
        rows.mapNotNull { row ->
            runCatching { json.decodeFromString(StoredChat.serializer(), row.json).toMessage() to row.deleted }.getOrNull()
        }
    }

    suspend fun countByUser(channelId: String, userId: String): Int = runCatching { dao.countByUser(channelId, userId) }.getOrDefault(0)

    suspend fun count(): Int = runCatching { dao.count() }.getOrDefault(0)

    suspend fun clear() = runCatching { dao.clear() }

    /**
     * Every [PRUNE_EVERY_MS], with the batch just written ([rows]): drops what is over the limits. Days count from when
     * the newest of them was sent if that is earlier than now: a phone whose date jumps ahead keeps its history.
     */
    private suspend fun prune(rows: List<LoggedMessage>) {
        val now = System.currentTimeMillis()
        if (abs(now - lastPrune) < PRUNE_EVERY_MS) return
        lastPrune = now
        val days = runCatching { settings.prefs.first().keepDays }.getOrDefault(ChatHistoryPrefs.DEFAULT_KEEP_DAYS)
        runCatching {
            dao.deleteOlderThan(minOf(now, rows.maxOf { it.sentAt }) - days * DAY_MS)
            rows.map { it.channelId }.distinct().forEach { dao.trimChannel(it, PER_CHANNEL) }
            dao.trimTo(MAX_TOTAL)
        }
    }

    companion object {
        const val PER_CHANNEL = 10_000
        /** Around 50 MB at worst (a message is a few hundred bytes of JSON). */
        const val MAX_TOTAL = 150_000
        private const val DAY_MS = 24 * 3600 * 1000L
        private const val PRUNE_EVERY_MS = 5 * 60 * 1000L
        /** How far back a clear reaches (as ModHistory's): about what chat still showed. */
        private const val CLEAR_WINDOW_MS = 6 * 3600 * 1000L
        private val json = Json { ignoreUnknownKeys = true }

        fun sentAt(m: ChatMessage): Long = m.timestampMillis ?: System.currentTimeMillis()
    }
}

/**
 * A chat message in a compact, stable form. Third-party emotes aren't stored: they are found again in the text
 * when the message is shown (with the emotes the channel has then).
 */
@Serializable
data class StoredChat(
    val id: String,
    @SerialName("c") val channelId: String,
    @SerialName("u") val userId: String,
    @SerialName("l") val login: String,
    @SerialName("n") val displayName: String,
    @SerialName("k") val color: String = "",
    @SerialName("b") val badges: List<String> = emptyList(),
    @SerialName("p") val parts: List<Part> = emptyList(),
    @SerialName("y") val type: String = "text",
    @SerialName("$") val bits: Int = 0,
    @SerialName("r") val reply: List<String>? = null,
    @SerialName("s") val source: String? = null,
    @SerialName("t") val timestamp: String,
    @SerialName("si") val sourceMessageId: String? = null,
    @SerialName("sb") val sourceBadges: List<String>? = null,
    @SerialName("rw") val reward: String? = null,
    /** A /me message. */
    @SerialName("me") val action: Boolean = false,
) {
    /** Text, or a Twitch emote ([e] = its ID, [a]: animated), a mention ([m] = login, [mu] = user ID) or a GIF ([g] = address, [gi] = ID). */
    @Serializable
    data class Part(
        val t: String,
        val e: String? = null,
        val a: Boolean = false,
        val m: String? = null,
        val mu: String? = null,
        val g: String? = null,
        val gi: String? = null,
    ) {
        val isText: Boolean get() = e == null && m == null && g == null
    }

    fun toMessage(): ChatMessage {
        val fragments = parts.map { p ->
            when {
                p.e != null -> Fragment.Emote(p.t, p.e, p.a)
                p.m != null -> Fragment.Mention(p.t, p.mu ?: "", p.m)
                p.g != null -> Fragment.Gif(p.t, p.gi.orEmpty(), p.g)
                else -> Fragment.Text(p.t)
            }
        }
        return ChatMessage(
            id = id,
            channelId = channelId,
            userId = userId,
            login = login,
            displayName = displayName,
            color = color,
            badges = badges.map { ChatMessage.Badge(it.substringBefore('/'), it.substringAfter('/')) },
            fragments = fragments,
            text = fragments.joinToString("") { it.text },
            messageType = type,
            bits = bits,
            reply = reply?.takeIf { it.size == 3 }?.let { ChatMessage.Reply(it[0], it[1], it[2]) },
            sourceChannelId = source,
            timestamp = timestamp,
            sourceMessageId = sourceMessageId,
            sourceBadges = sourceBadges?.map { ChatMessage.Badge(it.substringBefore('/'), it.substringAfter('/')) },
            rewardId = reward,
            action = action,
        )
    }

    companion object {
        fun of(m: ChatMessage) = StoredChat(
            id = m.id,
            channelId = m.channelId,
            userId = m.userId,
            login = m.login,
            displayName = m.displayName,
            color = m.color,
            badges = m.badges.map { "${it.setId}/${it.id}" },
            parts = mergeText(
                m.fragments.map { f ->
                    when (f) {
                        is Fragment.Emote -> Part(f.text, e = f.id, a = f.animated)
                        is Fragment.Mention -> Part(f.text, m = f.login, mu = f.userId.ifEmpty { null })
                        is Fragment.Gif -> Part(f.text, g = f.url, gi = f.id.ifEmpty { null })
                        else -> Part(f.text)
                    }
                },
            ),
            type = m.messageType,
            bits = m.bits,
            reply = m.reply?.let { listOf(it.parentMessageId, it.parentUserLogin, it.parentText) },
            source = m.sourceChannelId,
            timestamp = m.timestamp,
            sourceMessageId = m.sourceMessageId,
            sourceBadges = m.sourceBadges?.map { "${it.setId}/${it.id}" },
            reward = m.rewardId,
            action = m.action,
        )

        /** Neighbouring plain-text parts in one (third-party emotes and cheers become text). */
        private fun mergeText(parts: List<Part>): List<Part> {
            val out = mutableListOf<Part>()
            for (p in parts) {
                val last = out.lastOrNull()
                if (last != null && p.isText && last.isText) {
                    out[out.lastIndex] = last.copy(t = last.t + p.t)
                } else {
                    out += p
                }
            }
            return out
        }
    }
}
