package app.ultraviolet.di

import android.content.Context
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.sqlite.db.SupportSQLiteDatabase
import app.ultraviolet.backup.SettingsBackup
import app.ultraviolet.mod.NoteCopy
import app.ultraviolet.mod.db.ModDao
import app.ultraviolet.mod.db.ModDatabase
import app.ultraviolet.storage.KeepDamagedDatabase
import app.ultraviolet.storage.SafeFile
import app.ultraviolet.storage.SafetyCopies
import app.ultraviolet.twitch.eventsub.EventSubClient
import app.ultraviolet.twitch.helix.HelixClient
import app.ultraviolet.twitch.moderation.BulkBan
import app.ultraviolet.twitch.moderation.ModerationEvents
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import java.io.File
import javax.inject.Singleton

/** The mod toolkit's dependencies (its own module, so it doesn't touch AppModule). */
@Module
@InstallIn(SingletonComponent::class)
object ModModule {
    @Provides @Singleton
    fun database(@ApplicationContext context: Context): ModDatabase =
        Room.databaseBuilder(context, ModDatabase::class.java, "moderation.db")
            // Only a local cache and notes so far; a future schema change must ship a migration for the notes.
            .openHelperFactory(KeepDamagedDatabase())
            .addCallback(object : RoomDatabase.Callback() {
                // New, or anew after the one before was damaged or gone: the notes of the phone's last copy go in
                // (ModNotesCopy.putBack).
                override fun onCreate(db: SupportSQLiteDatabase) {
                    val notes = SafetyCopies(File(context.filesDir, "copies"))
                        .newest(SettingsBackup.MOD_NOTES) { b -> b.takeIf { NoteCopy.decode(it) != null } } ?: return
                    val waiting = SettingsBackup.notesFile(context.filesDir)
                    if (!waiting.exists()) runCatching { SafeFile.writeWhole(waiting, notes) }
                }
            })
            .build()

    @Provides
    fun dao(db: ModDatabase): ModDao = db.dao()

    @Provides @Singleton
    fun moderationEvents(eventSub: EventSubClient) = ModerationEvents(eventSub)

    @Provides
    fun bulkBan(helix: HelixClient) = BulkBan(helix)
}
