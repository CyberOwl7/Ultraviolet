package app.ultraviolet.mod.db

import androidx.room.AutoMigration
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.RoomDatabase
import androidx.room.Transaction
import kotlinx.coroutines.flow.Flow

/**
 * A chat message seen in a channel the user moderates, kept on the phone so the user card can show what someone
 * said earlier (Twitch has no API for a user's chat history). Only text, no badges or emotes: enough to judge a
 * person, small enough to keep two weeks of busy chats.
 */
@Entity(
    tableName = "messages",
    indices = [Index("channelId", "userId", "sentAt"), Index("sentAt"), Index("channelId", "sentAt"), Index("channelId", "deleted", "sentAt")],
)
data class StoredMessage(
    @PrimaryKey val id: String,
    val channelId: String,
    val userId: String,
    val login: String,
    val displayName: String,
    val text: String,
    val sentAt: Long,
    val deleted: Boolean = false,
)

/** A private note a moderator keeps about a user in one channel (never sent to Twitch). */
@Entity(tableName = "mod_notes", indices = [Index("channelId", "userId")])
data class ModNote(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val channelId: String,
    val userId: String,
    val userLogin: String,
    val text: String,
    val createdAt: Long,
)

/**
 * An entry of a channel's mod log (twitch/moderation/ModLog.kt), kept because Twitch lets no app read older ones.
 * [json]: the event itself, put into words when shown.
 */
@Entity(tableName = "mod_log", indices = [Index("channelId", "at"), Index("channelId", "targetId", "at"), Index("at")])
data class LoggedModEvent(
    @PrimaryKey val id: String,
    val channelId: String,
    val at: Long,
    /** ModLogKind's name. */
    val kind: String,
    /** The user it is about. */
    val targetId: String?,
    val json: String,
)

/** The channels the user moderates, cached so the mod UI appears at once when a channel opens. */
@Entity(tableName = "moderated_channels", primaryKeys = ["ownerId", "channelId"])
data class ModeratedChannelRow(
    /** The logged-in account this list belongs to. */
    val ownerId: String,
    val channelId: String,
    val login: String,
    val name: String,
    val fetchedAt: Long,
)

@Dao
interface ModDao {
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertMessages(messages: List<StoredMessage>)

    @Query("UPDATE messages SET deleted = 1 WHERE id = :id")
    suspend fun markDeleted(id: String)

    @Query("UPDATE messages SET deleted = 1 WHERE channelId = :channelId AND userId = :userId AND sentAt >= :since")
    suspend fun markUserDeleted(channelId: String, userId: String, since: Long)

    @Query("UPDATE messages SET deleted = 1 WHERE channelId = :channelId AND sentAt BETWEEN :since AND :until")
    suspend fun markAllDeleted(channelId: String, since: Long, until: Long)

    @Query("SELECT * FROM messages WHERE channelId = :channelId AND userId = :userId ORDER BY sentAt DESC LIMIT :limit")
    fun recentMessages(channelId: String, userId: String, limit: Int): Flow<List<StoredMessage>>

    /** The newest messages of [channelId] that contain [like] (a LIKE pattern, escaped with \\), or were written by such a name. */
    @Query(
        "SELECT * FROM messages WHERE channelId = :channelId AND " +
            "(text LIKE :like ESCAPE '\\' OR login LIKE :like ESCAPE '\\' OR displayName LIKE :like ESCAPE '\\') ORDER BY sentAt DESC LIMIT :limit",
    )
    fun search(channelId: String, like: String, limit: Int): Flow<List<StoredMessage>>

    @Query("SELECT * FROM messages WHERE channelId = :channelId ORDER BY sentAt DESC LIMIT :limit")
    fun latest(channelId: String, limit: Int): Flow<List<StoredMessage>>

    @Query("SELECT * FROM messages WHERE channelId = :channelId AND deleted = 1 ORDER BY sentAt DESC LIMIT :limit")
    fun deleted(channelId: String, limit: Int): Flow<List<StoredMessage>>

    @Query("UPDATE messages SET deleted = 1 WHERE id IN (:ids)")
    suspend fun markDeleted(ids: List<String>)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun addLog(entry: LoggedModEvent)

    @Query("SELECT * FROM mod_log WHERE channelId = :channelId ORDER BY at DESC LIMIT :limit")
    fun log(channelId: String, limit: Int): Flow<List<LoggedModEvent>>

    @Query("SELECT * FROM mod_log WHERE channelId = :channelId AND targetId = :userId ORDER BY at DESC LIMIT :limit")
    fun logOf(channelId: String, userId: String, limit: Int): Flow<List<LoggedModEvent>>

    @Query("DELETE FROM mod_log WHERE at < :before")
    suspend fun deleteLogOlderThan(before: Long)

    @Query("DELETE FROM mod_log WHERE id IN (SELECT id FROM mod_log ORDER BY at DESC LIMIT -1 OFFSET :keep)")
    suspend fun trimLogTo(keep: Int)

    @Query("SELECT COUNT(*) FROM messages WHERE channelId = :channelId AND userId = :userId")
    fun messageCount(channelId: String, userId: String): Flow<Int>

    /** Which of [userIds] wrote in [channelId] before [before] (to tell first-time chatters from regulars). */
    @Query("SELECT DISTINCT userId FROM messages WHERE channelId = :channelId AND userId IN (:userIds) AND sentAt < :before")
    suspend fun knownChatters(channelId: String, userIds: List<String>, before: Long): List<String>

    /** When the oldest stored message of [channelId] was sent; null when there is none. */
    @Query("SELECT MIN(sentAt) FROM messages WHERE channelId = :channelId")
    suspend fun oldestMessageAt(channelId: String): Long?

    @Query("DELETE FROM messages WHERE sentAt < :before")
    suspend fun deleteOlderThan(before: Long): Int

    /** Keeps the newest [keep] messages. */
    @Query("DELETE FROM messages WHERE id IN (SELECT id FROM messages ORDER BY sentAt DESC LIMIT -1 OFFSET :keep)")
    suspend fun trimTo(keep: Int): Int

    @Query("SELECT * FROM mod_notes WHERE channelId = :channelId AND userId = :userId ORDER BY createdAt DESC")
    fun notes(channelId: String, userId: String): Flow<List<ModNote>>

    @Query("SELECT * FROM mod_notes ORDER BY id")
    suspend fun allNotes(): List<ModNote>

    @Insert
    suspend fun addNote(note: ModNote)

    @Insert
    suspend fun addNotes(notes: List<ModNote>)

    @Query("DELETE FROM mod_notes WHERE id = :id")
    suspend fun deleteNote(id: Long)

    @Query("SELECT * FROM moderated_channels WHERE ownerId = :ownerId ORDER BY login")
    fun moderatedChannels(ownerId: String): Flow<List<ModeratedChannelRow>>

    @Query("SELECT * FROM moderated_channels WHERE ownerId = :ownerId")
    suspend fun moderatedChannelsNow(ownerId: String): List<ModeratedChannelRow>

    @Query("DELETE FROM moderated_channels WHERE ownerId = :ownerId")
    suspend fun clearModeratedChannels(ownerId: String)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertModeratedChannels(rows: List<ModeratedChannelRow>)

    @Transaction
    suspend fun replaceModeratedChannels(ownerId: String, rows: List<ModeratedChannelRow>) {
        clearModeratedChannels(ownerId)
        insertModeratedChannels(rows)
    }
}

@Database(
    entities = [StoredMessage::class, ModNote::class, ModeratedChannelRow::class, LoggedModEvent::class],
    version = 2,
    // 2: the mod log, and more indices on the messages.
    autoMigrations = [AutoMigration(from = 1, to = 2)],
)
abstract class ModDatabase : RoomDatabase() {
    abstract fun dao(): ModDao
}
