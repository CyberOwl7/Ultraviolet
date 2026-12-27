package app.ultraviolet

import android.app.Application
import android.content.Context
import android.os.Build
import android.widget.Toast
import app.ultraviolet.backup.PhoneBackup
import app.ultraviolet.debug.DebugLog
import androidx.hilt.work.HiltWorkerFactory
import androidx.work.Configuration
import app.ultraviolet.di.AppScope
import app.ultraviolet.language.AppLanguage
import app.ultraviolet.language.AppTexts
import app.ultraviolet.notify.LiveCheckWorker
import app.ultraviolet.session.ParkedAccounts
import app.ultraviolet.widget.LiveWidget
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
import kotlinx.coroutines.flow.drop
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
    @Inject lateinit var lastWatched: app.ultraviolet.clips.LastWatchedLog
    @Inject lateinit var watchedStreams: app.ultraviolet.streaks.WatchedStreams

    /** Started here: keeps copies of the app's data on the phone (backup/CopyKeeper). */
    @Inject lateinit var copies: app.ultraviolet.backup.CopyKeeper
    /** Started here: keeps the logins of the accounts not in use alive (session/AccountSwitcher). */
    @Inject lateinit var accounts: app.ultraviolet.session.AccountSwitcher
    /** Started here: daily backups to the folder the user picked, if any (backup/FolderBackups). */
    @Inject lateinit var folderBackups: app.ultraviolet.backup.FolderBackups

    @Inject lateinit var settings: app.ultraviolet.settings.SettingsStore
    @Inject lateinit var notificationPrefs: app.ultraviolet.notify.NotificationPrefs
    @Inject lateinit var watchStreaks: app.ultraviolet.streaks.WatchStreaks
    @Inject lateinit var downloads: app.ultraviolet.downloads.VideoDownloads
    @Inject @AppScope lateinit var scope: CoroutineScope

    /** The languages of the last configuration: other changes (a turn, dark mode) leave the texts alone. */
    private var locales: android.os.LocaleList? = null

    override fun attachBaseContext(base: Context) {
        AppLanguage.load(base)
        super.attachBaseContext(AppLanguage.wrap(base))
        AppTexts.install(this)
        locales = resources.configuration.locales
    }

    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        AppLanguage.setFormats()
        if (newConfig.locales != locales) {
            locales = newConfig.locales
            AppLanguage.changed()
        }
    }

    override fun onCreate() {
        // A restore picked in Settings › Backup & restore: its DataStores go in place before any is opened.
        val backup = PhoneBackup.of(this)
        val restore = runCatching { backup.atStart(System.currentTimeMillis()) }.getOrDefault(PhoneBackup.Outcome.Nothing)
        // Another account was chosen (session/AccountSwitcher): its files go in place, just as early.
        val switched = runCatching { ParkedAccounts(filesDir).atStart() }.getOrDefault(ParkedAccounts.Outcome.Failed)
        // Settings › Debug: keep the last crash. Before super.onCreate(), where Hilt builds the singletons injected
        // above: a crash in one of them at start is kept too.
        DebugLog.installCrashSaver(this)
        if (backup.onTrial) countCrashes(backup)
        super.onCreate()
        if (restore != PhoneBackup.Outcome.Nothing) {
            DebugLog.log("backup", "Restore: $restore")
            when (restore) {
                PhoneBackup.Outcome.Undone -> R.string.backup_undone
                PhoneBackup.Outcome.NotRestored -> R.string.backup_not_restored
                else -> null
            }?.let { Toast.makeText(this, it, Toast.LENGTH_LONG).show() }
            // The background checks as the restored settings have them.
            scope.launch {
                LiveCheckWorker.schedule(this@UltravioletApp, settings.goLiveNotifications.first(), notificationPrefs.current().intervalMinutes)
                watchStreaks.scheduleWorker()
            }
        }
        if (switched != ParkedAccounts.Outcome.Nothing) {
            DebugLog.log("accounts", "Switch: $switched")
            if (switched == ParkedAccounts.Outcome.Failed) Toast.makeText(this, R.string.accounts_not_switched, Toast.LENGTH_LONG).show()
            // The streak check and the "Live now" widget are the new account's.
            scope.launch { watchStreaks.scheduleWorker() }
            LiveWidget.refresh(this)
        }
        AppLanguage.handOver(this)
        // Nothing else draws the "Live now" widget in the new language before the next go-live check.
        scope.launch { AppLanguage.changes.drop(1).collect { LiveWidget.refresh(this@UltravioletApp) } }
        // Settings › Debug: log network changes (see debug/DebugLog).
        DebugLog.watchNetwork(this)
        // Bandwidth and latency learned in earlier launches: the first stream starts where the network left off.
        app.ultraviolet.playback.PlaybackMemoryStore.install(this)
        // Night mode (the players' compressor) is one switch kept across launches.
        app.ultraviolet.playback.NightMode.install(this)
        app.ultraviolet.ui.common.ForegroundActivity.register(this)
        // A signed-in Twitch page open when the process ended may have left the twitch.tv session cookie behind.
        app.ultraviolet.websession.WebSessionCookies.sweepAfterCrash(this)
        copies.start()
        accounts.start()
        folderBackups.start()
        whispers.start()
        shouts.start()
        mentionAlerts.start()
        watchTime.start()
        watchedStreams.start()
        downloads.start()
        lastWatched.start()
    }

    /** A restore the app crashes with is undone at a later start (PhoneBackup.atStart). */
    private fun countCrashes(backup: PhoneBackup) {
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, e ->
            backup.crashed()
            previous?.uncaughtException(thread, e)
        }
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
