package app.ultraviolet.di

import app.ultraviolet.debug.DebugLog
import app.ultraviolet.session.WebLoginStore
import app.ultraviolet.twitch.events.ChannelNowGql
import app.ultraviolet.twitch.events.EventBarGql
import app.ultraviolet.twitch.events.HypeTrainGql
import app.ultraviolet.twitch.extensions.ExtensionsGql
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import okhttp3.OkHttpClient
import javax.inject.Singleton

/** What runs in a channel besides its stream (Twitch's events, leaderboards, sponsors, hype trains) and its extensions. */
@Module
@InstallIn(SingletonComponent::class)
object EventsModule {
    @Provides @Singleton
    fun channelNow(http: OkHttpClient, webLogin: WebLoginStore) =
        ChannelNowGql(http, token = { webLogin.token }, log = { DebugLog.warn("events", it) })

    @Provides @Singleton
    fun eventBars(http: OkHttpClient) = EventBarGql(http)

    @Provides @Singleton
    fun hypeTrains(http: OkHttpClient) = HypeTrainGql(http)

    @Provides @Singleton
    fun extensions(http: OkHttpClient, webLogin: WebLoginStore) = ExtensionsGql(http, webToken = { webLogin.token })
}
