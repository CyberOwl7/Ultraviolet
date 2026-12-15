package app.ultraviolet.di

import app.ultraviolet.playback.IntegrityGrabber
import app.ultraviolet.session.IntegrityTokenStore
import app.ultraviolet.session.WebLoginStore
import app.ultraviolet.twitch.gql.GqlWhispers
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import okhttp3.OkHttpClient
import javax.inject.Singleton

/** Whisper history from Twitch's website API, read with the twitch.tv web login. */
@Module
@InstallIn(SingletonComponent::class)
object WhispersModule {
    @Provides @Singleton
    fun gqlWhispers(http: OkHttpClient, webLogin: WebLoginStore, integrity: IntegrityTokenStore, grabber: IntegrityGrabber) =
        GqlWhispers(http, webToken = { webLogin.token }, integrity = integrity::current, integrityGrab = grabber)
}
