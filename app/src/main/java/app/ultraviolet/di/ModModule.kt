package app.ultraviolet.di

import android.content.Context
import androidx.room.Room
import app.ultraviolet.mod.db.ModDao
import app.ultraviolet.mod.db.ModDatabase
import app.ultraviolet.twitch.eventsub.EventSubClient
import app.ultraviolet.twitch.helix.HelixClient
import app.ultraviolet.twitch.moderation.BulkBan
import app.ultraviolet.twitch.moderation.ModerationEvents
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

/** The mod toolkit's dependencies (its own module, so it doesn't touch AppModule). */
@Module
@InstallIn(SingletonComponent::class)
object ModModule {
    @Provides @Singleton
    fun database(@ApplicationContext context: Context): ModDatabase =
        Room.databaseBuilder(context, ModDatabase::class.java, "moderation.db")
            // Only a local cache and notes so far; a future schema change must ship a migration for the notes.
            .build()

    @Provides
    fun dao(db: ModDatabase): ModDao = db.dao()

    @Provides @Singleton
    fun moderationEvents(eventSub: EventSubClient) = ModerationEvents(eventSub)

    @Provides
    fun bulkBan(helix: HelixClient) = BulkBan(helix)
}
