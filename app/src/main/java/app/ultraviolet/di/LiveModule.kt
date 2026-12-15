package app.ultraviolet.di

import app.ultraviolet.debug.DebugLog
import app.ultraviolet.session.WebLoginStore
import app.ultraviolet.twitch.emotes.SevenTvEventApi
import app.ultraviolet.twitch.live.HermesClient
import app.ultraviolet.twitch.live.LiveStateGql
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import javax.inject.Singleton

/** Live events: Twitch's Hermes socket (polls, predictions, hype trains, pins, redemptions) and 7TV's EventAPI. */
@Module
@InstallIn(SingletonComponent::class)
object LiveModule {
    /**
     * Authenticates with the twitch.tv web login when there is one (only that token is accepted for the user's own
     * topics); a login or logout drops the socket so it reconnects as the new user (or anonymously).
     */
    @Provides @Singleton
    fun hermes(http: OkHttpClient, webLogin: WebLoginStore, @AppScope scope: CoroutineScope): HermesClient =
        HermesClient(http, scope, authToken = { webLogin.token }, log = { DebugLog.log("live", it) }).also { hermes ->
            scope.launch { webLogin.login.drop(1).distinctUntilChanged().collect { hermes.connectionLost() } }
        }

    @Provides @Singleton
    fun liveState(http: OkHttpClient) = LiveStateGql(http)

    @Provides @Singleton
    fun sevenTvEvents(http: OkHttpClient, @AppScope scope: CoroutineScope) =
        SevenTvEventApi(http, scope, log = { DebugLog.log("7tv", it) })
}
