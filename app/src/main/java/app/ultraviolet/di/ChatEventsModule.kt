package app.ultraviolet.di

import app.ultraviolet.playback.IntegrityGrabber
import app.ultraviolet.session.IntegrityTokenStore
import app.ultraviolet.session.WebLoginStore
import app.ultraviolet.twitch.publicapi.ViewerGql
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import okhttp3.OkHttpClient
import javax.inject.Singleton

/** Viewer-side chat extras (channel points, follow age) from Twitch's website API; its own module. */
@Module
@InstallIn(SingletonComponent::class)
object ChatEventsModule {
    @Provides @Singleton
    fun viewerGql(http: OkHttpClient, webLogin: WebLoginStore, integrity: IntegrityTokenStore, grabber: IntegrityGrabber) =
        ViewerGql(http, webToken = { webLogin.token }, integrity = integrity::current, integrityGrab = grabber)
}
