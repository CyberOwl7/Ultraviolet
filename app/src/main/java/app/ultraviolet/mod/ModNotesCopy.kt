package app.ultraviolet.mod

import android.content.Context
import app.ultraviolet.backup.SettingsBackup
import app.ultraviolet.debug.DebugLog
import app.ultraviolet.mod.db.ModDao
import app.ultraviolet.mod.db.ModNote
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import javax.inject.Inject
import javax.inject.Singleton

/** A private moderation note as a backup has it. */
@Serializable
data class NoteCopy(val channelId: String, val userId: String, val userLogin: String = "", val text: String, val createdAt: Long) {
    companion object {
        private val json = Json { ignoreUnknownKeys = true }
        private val list = ListSerializer(serializer())

        fun encode(notes: List<ModNote>): ByteArray =
            json.encodeToString(list, notes.map { NoteCopy(it.channelId, it.userId, it.userLogin, it.text, it.createdAt) }).toByteArray()

        fun decode(bytes: ByteArray): List<NoteCopy>? = runCatching { json.decodeFromString(list, bytes.decodeToString()) }.getOrNull()

        /** Those of [copies] that aren't among [notes]: a restore adds notes, it never takes one away. */
        fun missing(copies: List<NoteCopy>, notes: List<ModNote>): List<ModNote> {
            val have = notes.map { NoteCopy(it.channelId, it.userId, "", it.text, it.createdAt) }.toSet()
            return copies.distinct().filter { it.copy(userLogin = "") !in have }
                .map { ModNote(channelId = it.channelId, userId = it.userId, userLogin = it.userLogin, text = it.text, createdAt = it.createdAt) }
        }
    }
}

/** The moderation notes for a backup, and back from one. They exist nowhere but in this phone's database. */
@Singleton
class ModNotesCopy @Inject constructor(
    @ApplicationContext private val context: Context,
    private val dao: ModDao,
) {
    private val lock = Mutex()

    /** All notes; null when there are none. */
    suspend fun read(): ByteArray? {
        putBack()
        return dao.allNotes().takeIf { it.isNotEmpty() }?.let(NoteCopy::encode)
    }

    /** Adds the notes a restore left waiting, or those of the last copy after the database was lost (ModModule). */
    suspend fun putBack() = lock.withLock {
        withContext(Dispatchers.IO) {
            val notes = dao.allNotes() // first: opening the database is what finds it damaged
            val file = SettingsBackup.notesFile(context.filesDir)
            if (!file.exists()) return@withContext
            val missing = NoteCopy.missing(NoteCopy.decode(file.readBytes()).orEmpty(), notes)
            dao.addNotes(missing)
            file.delete()
            DebugLog.log("backup", "${missing.size} moderation notes put back")
        }
    }
}
