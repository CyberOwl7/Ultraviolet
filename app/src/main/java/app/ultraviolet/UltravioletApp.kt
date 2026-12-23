package app.ultraviolet

import android.app.Application
import android.os.Build
import app.ultraviolet.debug.DebugLog
import androidx.hilt.work.HiltWorkerFactory
import androidx.work.Configuration
import app.ultraviolet.di.AppScope
import app.ultraviolet.notify.LiveCheckWorker
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.gif.AnimatedImageDecoder
import coil3.gif.GifDecoder
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import dagger.hilt.android.HiltAndroidApp
import okhttp3.Dispatcher
import okhttp3.OkHttpClient
import javax.inject.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.first

@HiltAndroidApp
class UltravioletApp : Application(), Configuration.Provider, SingletonImageLoader.Factory {
    @Inject lateinit var workerFactory: HiltWorkerFactory
    @Inject lateinit var http: OkHttpClient
    /** Created here so it listens for watch streak bonuses whenever a stream plays (see StreakEarned). */
    @Inject lateinit var streakEarned: app.ultraviolet.streaks.StreakEarned
    /** Created here so the user's scriptlet rules are ready before the first Twitch page opens (see UserScripts). */
    @Inject lateinit var userScripts: app.ultraviolet.web.UserScripts
    /** Created here so its experimental minute-watched reports follow the player from the start (off by default). */
    @Inject lateinit var watchReporter: app.ultraviolet.streaks.WatchReporter
    /** Created here so the chosen date and time formats apply from the first screen (see DateTimeSettings). */
    @Inject lateinit var dateTime: app.ultraviolet.settings.DateTimeSettings
    /** Created here so the launcher's long-press shortcuts follow the channels watched (widget/ChannelShortcuts). */
    @Inject lateinit var channelShortcuts: app.ultraviolet.widget.ChannelShortcuts
    /** Started here: listens for whispers while the app is open or plays (whispers/Whispers). */
    @Inject lateinit var whispers: app.ultraviolet.whispers.Whispers
    /** Started here: asks Twitch whether this account has Shouts, and listens for them (shouts/Shouts). */
    @Inject lateinit var shouts: app.ultraviolet.shouts.Shouts
    /** Started here: notifies of @mentions in chats playing while the app is out of sight (chat/MentionAlerts). */
    @Inject lateinit var mentionAlerts: app.ultraviolet.chat.MentionAlerts

    @Inject lateinit var watchTime: app.ultraviolet.stats.WatchTime
    /** Started here: notes the streams watched in the app for the streak check (streaks/WatchedStreams). */
    @Inject lateinit var watchedStreams: app.ultraviolet.streaks.WatchedStreams

    @Inject lateinit var settings: app.ultraviolet.settings.SettingsStore
    @Inject lateinit var notificationPrefs: app.ultraviolet.notify.NotificationPrefs
    @Inject lateinit var watchStreaks: app.ultraviolet.streaks.WatchStreaks
    @Inject @AppScope lateinit var scope: CoroutineScope

    override fun onCreate() {
        // A restore picked in Settings › Backup & restore: its DataStores go in place before any is opened.
        val restored = runCatching {
            app.ultraviolet.backup.SettingsBackup.applyStaged(java.io.File(filesDir, "restore"), java.io.File(filesDir, "datastore"))
        }.getOrDefault(0)
        // Settings › Debug: keep the last crash. Before super.onCreate(), where Hilt builds the singletons injected
        // above: a crash in one of them at start is kept too.
        DebugLog.installCrashSaver(this)
        super.onCreate()
        if (restored > 0) {
            DebugLog.log("backup", "Restored $restored settings stores from a backup")
            // The background checks as the restored settings have them.
            scope.launch {
                LiveCheckWorker.schedule(this@UltravioletApp, settings.goLiveNotifications.first(), notificationPrefs.current().intervalMinutes)
                watchStreaks.scheduleWorker()
            }
        }
        // Settings › Debug: log network changes (see debug/DebugLog).
        DebugLog.watchNetwork(this)
        // Bandwidth and latency learned in earlier launches: the first stream starts where the network left off.
        app.ultraviolet.playback.PlaybackMemoryStore.install(this)
        // Night mode (the players' compressor) is one switch kept across launches.
        app.ultraviolet.playback.NightMode.install(this)
        app.ultraviolet.ui.common.ForegroundActivity.register(this)
        // A signed-in Twitch page open when the process ended may have left the twitch.tv session cookie behind.
        app.ultraviolet.websession.WebSessionCookies.sweepAfterCrash(this)
        whispers.start()
        shouts.start()
        mentionAlerts.start()
        watchTime.start()
        watchedStreams.start()
    }

    override val workManagerConfiguration: Configuration
        get() = Configuration.Builder().setWorkerFactory(workerFactory).build()

    /**
     * Images (thumbnails, avatars, badges, emotes) share the app's connections, but not its queue: OkHttp sends five
     * requests to a host at once, four of which a channel's emote pre-loading holds, so the emotes on screen came
     * through one at a time while a big set downloaded.
     */
    private val imageHttp by lazy {
        http.newBuilder().dispatcher(Dispatcher().apply { maxRequests = IMAGE_REQUESTS; maxRequestsPerHost = IMAGE_REQUESTS_PER_HOST }).build()
    }

    /** Animated emotes play. */
    override fun newImageLoader(context: PlatformContext): ImageLoader = ImageLoader.Builder(context)
        .components {
            add(OkHttpNetworkFetcherFactory(callFactory = { imageHttp }))
            if (Build.VERSION.SDK_INT >= 28) add(AnimatedImageDecoder.Factory()) else add(GifDecoder.Factory())
        }
        .build()

    private companion object {
        const val IMAGE_REQUESTS = 32
        const val IMAGE_REQUESTS_PER_HOST = 12
    }
}
