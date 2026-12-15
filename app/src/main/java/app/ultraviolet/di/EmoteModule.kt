package app.ultraviolet.di

import android.content.Context
import app.ultraviolet.emotes.EmoteSetFiles
import app.ultraviolet.settings.SettingsStore
import app.ultraviolet.twitch.emotes.BttvEmotes
import app.ultraviolet.twitch.emotes.EmoteRepository
import app.ultraviolet.twitch.emotes.FfzEmotes
import app.ultraviolet.twitch.emotes.RoomEmotes
import app.ultraviolet.twitch.emotes.SevenTvEmotes
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import javax.inject.Singleton

/** Third-party emotes. Its own module (not AppModule) so parallel branches don't edit the same file. */
@Module
@InstallIn(SingletonComponent::class)
object EmoteModule {
    /** One cache for the whole app: global emotes are shared by every channel screen; sets are kept on disk too. */
    @Provides @Singleton
    fun emoteRepository(http: OkHttpClient, sevenTv: SevenTvEmotes, @ApplicationContext context: Context) =
        EmoteRepository(listOf(sevenTv, BttvEmotes(http), FfzEmotes(http)), store = EmoteSetFiles(context))

    /** Shared, so 7TV's live updates (emotes/LiveEmotes) know each channel's active set from the last download. */
    @Provides @Singleton
    fun sevenTvEmotes(http: OkHttpClient) = SevenTvEmotes(http)

    /**
     * 7TV/BTTV/FFZ emotes per chat room: shared chat and multi-channel chats resolve each message in its own room.
     * Follows the per-service switches in Settings.
     */
    @Provides @Singleton
    fun roomEmotes(repository: EmoteRepository, settings: SettingsStore, @AppScope scope: CoroutineScope) =
        RoomEmotes(repository, scope).also { rooms -> scope.launch { settings.emoteProviders.collect { rooms.setEnabled(it) } } }
}
