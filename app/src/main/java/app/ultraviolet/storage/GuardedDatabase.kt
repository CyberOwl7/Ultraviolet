package app.ultraviolet.storage

import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import app.ultraviolet.debug.DebugLog
import java.io.File

/**
 * For a Room database with something in it that exists nowhere else: a damaged one is moved to [DamagedFiles], where
 * Android would delete it, and Room starts a new one (its `onCreate` callback can fill it from a copy).
 */
class KeepDamagedDatabase : SupportSQLiteOpenHelper.Factory {
    private val framework = FrameworkSQLiteOpenHelperFactory()

    override fun create(configuration: SupportSQLiteOpenHelper.Configuration): SupportSQLiteOpenHelper = framework.create(
        SupportSQLiteOpenHelper.Configuration(
            configuration.context, configuration.name, Callback(configuration.callback),
            configuration.useNoBackupDirectory, configuration.allowDataLossOnRecovery,
        ),
    )

    private class Callback(private val room: SupportSQLiteOpenHelper.Callback) : SupportSQLiteOpenHelper.Callback(room.version) {
        override fun onConfigure(db: SupportSQLiteDatabase) = room.onConfigure(db)
        override fun onCreate(db: SupportSQLiteDatabase) = room.onCreate(db)
        override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = room.onUpgrade(db, oldVersion, newVersion)
        override fun onDowngrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = room.onDowngrade(db, oldVersion, newVersion)
        override fun onOpen(db: SupportSQLiteDatabase) = room.onOpen(db)

        override fun onCorruption(db: SupportSQLiteDatabase) {
            val path = db.path
            runCatching { db.close() }
            if (path != null) moveDatabaseAside(File(path))
        }
    }
}

/** Moves damaged database [file] and what SQLite keeps next to it out of the way. */
internal fun moveDatabaseAside(file: File) {
    DebugLog.error("storage", "Database ${file.name} was damaged: moved aside")
    listOf("", "-wal", "-shm", "-journal").forEach { DamagedFiles.moveAside(File(file.path + it)) }
}
