package app.ultraviolet.downloads

import android.content.Context
import android.database.DatabaseUtils
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.database.DatabaseProvider
import androidx.media3.database.StandaloneDatabaseProvider
import app.ultraviolet.debug.DebugLog
import app.ultraviolet.storage.SafeFile
import app.ultraviolet.storage.moveDatabaseAside
import java.io.File

/**
 * Media3's database of the offline videos, in the file its own StandaloneDatabaseProvider uses. It says which video
 * each piece in the downloads folder belongs to, and Media3 deletes the pieces it doesn't list: without this file every
 * saved video would go at the next start, also those Twitch no longer has. So a copy is kept ([keepCopy], after
 * each finished download), and takes the place of a damaged or missing one. The only one to open that file: its lock
 * ends when the copy has been read.
 */
@OptIn(UnstableApi::class)
class DownloadDatabase private constructor(context: Context, private val file: File, private val copy: File) :
    SQLiteOpenHelper(context, file.name, null, VERSION, { db ->
        runCatching { db.close() }
        moveDatabaseAside(file)
        putBack(copy, file)
    }),
    DatabaseProvider {

    constructor(context: Context) : this(context, context.getDatabasePath(NAME), File(context.filesDir, "downloads_index.db"))

    init {
        // One file, whole whenever no one writes to it: what a copy needs.
        setWriteAheadLoggingEnabled(false)
        if (!file.exists()) putBack(copy, file)
    }

    override fun onCreate(db: SQLiteDatabase) = Unit // each part of Media3 makes its own tables
    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
    override fun onDowngrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit

    private var checked = false

    /** Before the first use, on Media3's thread: damage Media3 comes across halfway leaves it without any video until the next start. */
    @Synchronized
    private fun lookThrough() {
        if (checked) return
        checked = true
        // Damage that stops it with an exception has been seen to by then, by the handler above.
        val sound = runCatching { isSound(super.getWritableDatabase()) }.getOrDefault(true)
        if (sound) return
        close()
        moveDatabaseAside(file)
        putBack(copy, file)
    }

    override fun getWritableDatabase(): SQLiteDatabase {
        lookThrough()
        return super.getWritableDatabase()
    }

    override fun getReadableDatabase(): SQLiteDatabase {
        lookThrough()
        return super.getReadableDatabase()
    }

    /** The database as it is now is what comes back should it get lost. Off the main thread. */
    fun keepCopy() {
        runCatching {
            val db = writableDatabase
            db.beginTransaction() // no one else writes meanwhile
            try {
                check(isSound(db)) { "damaged" }
                val fresh = File(copy.path + ".tmp")
                SafeFile.writeWhole(fresh, file.readBytes())
                SafeFile.replace(fresh, copy)
            } finally {
                db.endTransaction()
            }
        }.onFailure { DebugLog.warn("downloads", "Download list not copied (${it.javaClass.simpleName})") }
    }

    private companion object {
        const val NAME = StandaloneDatabaseProvider.DATABASE_NAME
        const val VERSION = 1

        fun isSound(db: SQLiteDatabase): Boolean = DatabaseUtils.stringForQuery(db, "PRAGMA quick_check(1)", null) == "ok"

        /** The copy itself goes there (the next one is made soon): should it be damaged too, it isn't tried forever. */
        fun putBack(copy: File, file: File) {
            if (!copy.exists()) return
            runCatching {
                file.parentFile?.mkdirs()
                SafeFile.replace(copy, file)
            }
            DebugLog.warn("downloads", "Download list put back from its copy")
        }
    }
}
