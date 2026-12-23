package app.ultraviolet.di

import app.ultraviolet.playback.IntegrityGrabber
import app.ultraviolet.session.IntegrityTokenStore
import app.ultraviolet.session.WebLoginStore
import app.ultraviolet.twitch.gql.GqlShouts
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import okhttp3.OkHttpClient
import javax.inject.Singleton

/** Streamer Shouts from Twitch's website API, with the twitch.tv web login. */
@Module
@InstallIn(SingletonComponent::class)
object ShoutsModule {
    @Provides @Singleton
    fun gqlShouts(http: OkHttpClient, webLogin: WebLoginStore, integrity: IntegrityTokenStore, grabber: IntegrityGrabber) =
        GqlShouts(http, webToken = { webLogin.token }, integrity = integrity::current, integrityGrab = grabber)
}
