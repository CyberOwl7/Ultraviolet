package app.ultraviolet.di

import app.ultraviolet.twitch.chat.ChatLogArchive
import app.ultraviolet.twitch.chat.RecentMessages
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import okhttp3.OkHttpClient
import javax.inject.Singleton

/** Chat history (its own module, so it doesn't touch AppModule). */
@Module
@InstallIn(SingletonComponent::class)
object ChatModule {
    @Provides @Singleton
    fun recentMessages(http: OkHttpClient) = RecentMessages(http)

    @Provides @Singleton
    fun chatLogArchive(http: OkHttpClient) = ChatLogArchive(http)
}
