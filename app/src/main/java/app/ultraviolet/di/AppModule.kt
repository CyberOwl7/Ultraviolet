package app.ultraviolet.di

import android.os.SystemClock
import app.ultraviolet.BuildConfig
import app.ultraviolet.playback.ClockSampling
import app.ultraviolet.playback.IntegrityGrabber
import app.ultraviolet.session.SessionStore
import app.ultraviolet.settings.PlaybackPrefs
import app.ultraviolet.settings.PlaybackSettings
import app.ultraviolet.session.WebLoginStore
import app.ultraviolet.twitch.auth.DeviceCodeAuth
import app.ultraviolet.twitch.auth.TokenProvider
import app.ultraviolet.twitch.chat.AnonymousChat
import app.ultraviolet.twitch.chat.ChatRepository
import app.ultraviolet.twitch.eventsub.EventSubClient
import app.ultraviolet.twitch.helix.HelixClient
import app.ultraviolet.twitch.playback.BackupStreams
import app.ultraviolet.twitch.playback.RecordingStreams
import app.ultraviolet.twitch.playback.PlaybackResolver
import app.ultraviolet.twitch.playback.ServerClock
import app.ultraviolet.twitch.playback.TokenStyle
import app.ultraviolet.twitch.publicapi.TwitchPublic
import app.ultraviolet.twitch.spade.MinuteWatched
import dagger.Binds
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn
import okhttp3.ConnectionSpec
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit
import javax.inject.Qualifier
import javax.inject.Singleton

/** A scope that lives as long as the app process (for the shared chat connection and the session). */
@Qualifier
@Retention(AnnotationRetention.BINARY)
annotation class AppScope

@Module
@InstallIn(SingletonComponent::class)
object AppModule {
    /**
     * Lives as long as the app. An exception nothing caught in one of its jobs (a background loop, a socket reader)
     * ends only that job and goes to the debug log: without the handler it would reach the thread and close the app.
     */
    @Provides @Singleton @AppScope
    fun appScope(): CoroutineScope = CoroutineScope(
        SupervisorJob() + Dispatchers.Default + CoroutineExceptionHandler { _, e ->
            if (e !is Exception) throw e // out of memory and the like: still a crash, with its report
            app.ultraviolet.debug.DebugLog.error("app", "Background task failed", e)
        },
    )

    /** How far the phone's clock is off from Twitch's (for latency figures and catching up). */
    @Provides @Singleton
    fun serverClock(): ServerClock = ServerClock(monotonicMs = SystemClock::elapsedRealtime)

    @Provides @Singleton
    fun okHttp(
        clock: ServerClock,
        dataSaver: app.ultraviolet.settings.DataSaver,
        tvLogin: dagger.Lazy<app.ultraviolet.session.TvLoginStore>,
        webLogin: dagger.Lazy<WebLoginStore>,
    ): OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .pingInterval(0, TimeUnit.SECONDS) // EventSub has its own keepalive
        // Encrypted connections only, also when an answer names an http:// address or redirects to one. The phone would
        // let those through (network_security_config.xml says why); OBS and a chat log service the user entered with
        // http:// allow it for themselves (ObsClient, ChatLogArchive).
        .connectionSpecs(listOf(ConnectionSpec.MODERN_TLS))
        // Integrity-guarded GQL mutations try the Android TV login first, when there is one (TvGqlInterceptor).
        .addInterceptor(app.ultraviolet.session.TvGqlInterceptor(tvLogin, webLogin))
        .addInterceptor { chain ->
            // Settings › Data saver: "Cut the connection" on metered networks refuses everything the app sends.
            if (dataSaver.blocksAll()) throw app.ultraviolet.settings.DataSaverBlocked()
            // A request with its own keeps it: the integrity token goes with the browser it was made for, and the
            // watched-minutes report with the one it names.
            val request = chain.request()
            chain.proceed(
                if (request.header("User-Agent") != null) request
                else request.newBuilder().header("User-Agent", "Ultraviolet/${BuildConfig.VERSION_NAME} (Android)").build(),
            )
        }
        .addNetworkInterceptor(ClockSampling(clock))
        .build()

    @Provides @Singleton
    fun deviceCodeAuth(http: OkHttpClient) = DeviceCodeAuth(http, BuildConfig.TWITCH_CLIENT_ID)

    @Provides @Singleton
    fun helix(http: OkHttpClient, tokens: TokenProvider) = HelixClient(http, BuildConfig.TWITCH_CLIENT_ID, tokens)

    @Provides @Singleton
    fun eventSub(http: OkHttpClient, helix: HelixClient, @AppScope scope: CoroutineScope) =
        EventSubClient(http, helix, scope, log = { app.ultraviolet.debug.DebugLog.log("chat", it) })

    @Provides @Singleton
    fun chat(eventSub: EventSubClient, helix: HelixClient) = ChatRepository(eventSub, helix)

    @Provides @Singleton
    fun ircActions(http: OkHttpClient) = app.ultraviolet.twitch.chat.IrcActionSender(http)

    @Provides @Singleton
    fun playback(
        http: OkHttpClient,
        webLogin: WebLoginStore,
        settings: PlaybackSettings,
        integrity: IntegrityGrabber,
        @AppScope scope: CoroutineScope,
    ): PlaybackResolver {
        val prefs = settings.prefs.stateIn(scope, SharingStarted.Eagerly, PlaybackPrefs())
        return PlaybackResolver(
            http,
            webAuthToken = { webLogin.token },
            tokenStyle = {
                val p = prefs.value
                if (p.experimentalToken) TokenStyle.Experimental(p.experimentalAv1, p.tokenProxy)
                else TokenStyle.Ultraviolet
            },
            integrityGrab = integrity,
        )
    }

    /** Channel videos and clips (the video player): with the twitch.tv login for sub-only videos. */
    @Provides @Singleton
    fun videoPlayback(http: OkHttpClient, webLogin: WebLoginStore) =
        app.ultraviolet.twitch.playback.VideoPlaybackResolver(http, webAuthToken = { webLogin.token })

    /** Experimental minute-watched reports (WatchReporter). */
    @Provides @Singleton
    fun minuteWatched(http: OkHttpClient) = MinuteWatched(http) { reason ->
        app.ultraviolet.debug.DebugLog.warn("streaks", "Minute-watched report couldn't connect (${app.ultraviolet.debug.DebugLog.reason(reason)}): sending it with spade looked up over HTTPS (ad-blocking DNS?)")
    }

    /** Channel data without a login (guest mode). */
    @Provides @Singleton
    fun twitchPublic(http: OkHttpClient) = TwitchPublic(http)

    /** Read-only chat without a login (guest mode). */
    @Provides @Singleton
    fun anonymousChat(http: OkHttpClient) = AnonymousChat(http)

    @Provides @Singleton
    fun backupStreams(resolver: PlaybackResolver, http: OkHttpClient) = BackupStreams(resolver, http)

    @Provides @Singleton
    fun recordingStreams(videos: app.ultraviolet.twitch.playback.VideoPlaybackResolver, http: OkHttpClient) = RecordingStreams(http, videos)
}

@Module
@InstallIn(SingletonComponent::class)
abstract class BindingsModule {
    @Binds abstract fun tokenProvider(store: SessionStore): TokenProvider

    @Binds abstract fun checkRuns(requests: app.ultraviolet.check.TwitchRequests): app.ultraviolet.check.CheckRuns
}
