package app.ultraviolet.di

import app.ultraviolet.playback.IntegrityGrabber
import app.ultraviolet.session.IntegrityTokenStore
import app.ultraviolet.session.WebLoginStore
import app.ultraviolet.twitch.gql.DropsGql
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import okhttp3.OkHttpClient
import javax.inject.Singleton

/** Twitch drops (progress and claims) from Twitch's website API, with the twitch.tv web login; its own module. */
@Module
@InstallIn(SingletonComponent::class)
object DropsModule {
    @Provides @Singleton
    fun dropsGql(http: OkHttpClient, webLogin: WebLoginStore, integrity: IntegrityTokenStore, grabber: IntegrityGrabber) =
        DropsGql(http, webToken = { webLogin.token }, integrity = integrity::current, integrityGrab = grabber)
}
