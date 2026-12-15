package app.ultraviolet.di

import app.ultraviolet.playback.IntegrityGrabber
import app.ultraviolet.session.IntegrityTokenStore
import app.ultraviolet.session.WebLoginStore
import app.ultraviolet.twitch.gql.GqlFollows
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import okhttp3.OkHttpClient
import javax.inject.Singleton

/** Start screen, follows and login (branch claude/navigation-login); own module so AppModule stays untouched. */
@Module
@InstallIn(SingletonComponent::class)
object NavModule {
    /** Follow/unfollow through Twitch's website API, with the twitch.tv web login (sent only to gql.twitch.tv). */
    @Provides @Singleton
    fun gqlFollows(http: OkHttpClient, webLogin: WebLoginStore, integrity: IntegrityTokenStore, grabber: IntegrityGrabber) =
        GqlFollows(http, webToken = { webLogin.token }, integrity = integrity::current, integrityGrab = grabber)
}
