package app.ultraviolet.emotes

import android.content.Context
import android.content.res.Configuration
import androidx.hilt.work.HiltWorker
import androidx.work.BackoffPolicy
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import app.ultraviolet.background.BackgroundDownloads
import app.ultraviolet.channels.ChannelDirectory
import app.ultraviolet.channels.LiveSeen
import app.ultraviolet.channels.SavedChannels
import app.ultraviolet.di.AppScope
import app.ultraviolet.session.SessionState
import app.ultraviolet.session.SessionStore
import app.ultraviolet.settings.SettingsStore
import app.ultraviolet.twitch.catching
import app.ultraviolet.twitch.emotes.EmoteRepository
import app.ultraviolet.twitch.emotes.getChannelEmotes
import app.ultraviolet.twitch.helix.HelixClient
import app.ultraviolet.twitch.orElse
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Pre-loads emotes in the background: the Twitch channel emotes and 7TV/BTTV/FFZ sets of followed and saved channels
 * that were live in the last 7 days ([LiveSeen]), so their chat shows emotes at once and even offline-ish.
 *
 * Works in small chunks: each run (about every [PERIOD_HOURS] hours) checks at most [CHANNELS_PER_RUN] channels,
 * the longest-unchecked first, each at most once a day. Sets are re-checked with conditional requests where the
 * service supports them (BTTV, FFZ: an unchanged set is a 304); images already on disk are never downloaded again,
 * so after the first run only new emotes cost data. At most [IMAGES_PER_CHANNEL] images per channel (those its chat
 * uses most first) and [IMAGES_PER_RUN] per run, two at a time.
 *
 * Never competes with using the app: it doesn't start while the app is on screen or a stream plays, and stops as
 * soon as either happens ([BackgroundDownloads.inActiveUse]); Wi-Fi only by default, battery and storage not low.
 */
@HiltWorker
class EmoteCacheWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted params: WorkerParameters,
    private val prefs: EmotePrefs,
    private val background: BackgroundDownloads,
    private val liveSeen: LiveSeen,
    private val session: SessionStore,
    private val helix: HelixClient,
    private val directory: ChannelDirectory,
    private val savedChannels: SavedChannels,
    private val settings: SettingsStore,
    private val repository: EmoteRepository,
    private val prefetcher: EmotePrefetcher,
    private val usage: EmoteUsageStore,
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        if (!prefs.precache.first()) return Result.success()
        if (background.inActiveUse()) return Result.retry() // try again later, when nobody is watching
        val state = session.state.filter { it !is SessionState.Loading }.first()
        val account = (state as? SessionState.LoggedIn)?.account
        if (account == null && state != SessionState.Guest) return Result.success()

        learnWhoIsLive(account?.userId)
        val now = System.currentTimeMillis()
        val enabled = settings.emoteProviders.first()
        val scale = prefetcher.chatScale()
        val dark = (applicationContext.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
        val stop = { isStopped || background.inActiveUse() }
        var budget = IMAGES_PER_RUN

        if (now - liveSeen.globalsCheckedAt() >= LiveSeen.RECHECK_MS) {
            val globals = runCatching { repository.revalidate(null, enabled) }.getOrDefault(emptyList())
            if (globals.isNotEmpty() && globals.none { it.failed }) {
                val urls = globals.flatMap { it.set.emotes }.map { EmotePrefetcher.chatUrl(it, scale, dark) }
                budget -= prefetcher.downloadMissing(urls.take(budget), stop = stop)
                if (!stop()) liveSeen.markGlobalsChecked(now)
            }
        }

        for (channel in LiveSeen.due(liveSeen.all(), now, CHANNELS_PER_RUN)) {
            if (stop() || budget <= 0) break
            catching {
                val sets = repository.revalidate(channel.id, enabled)
                val twitch = if (account == null) emptyList() else runCatching { helix.getChannelEmotes(channel.id) }.getOrDefault(emptyList())
                val urls = (
                    usage.hot(channel.id) +
                        twitch.map { EmotePrefetcher.chatUrl(it, scale, dark) } +
                        sets.flatMap { it.set.emotes }.map { EmotePrefetcher.chatUrl(it, scale, dark) }
                    ).distinct().take(IMAGES_PER_CHANNEL)
                budget -= prefetcher.downloadMissing(urls.take(budget), stop = stop)
                if (!stop()) liveSeen.markChecked(channel.id, now)
            }.orElse { _ ->
                // One channel failing (a service down) doesn't stop the others; it is tried again next run.
            }
        }
        return Result.success()
    }

    /** Records which followed and saved channels are live now (also when the user hasn't opened the app). */
    private suspend fun learnWhoIsLive(userId: String?) {
        catching {
            val followed = userId?.let { helix.getAllFollowedStreams(it) }.orEmpty()
            val saved = directory.liveStreams(savedChannels.current().map { it.id })
            liveSeen.record((followed + saved).distinctBy { it.userId })
        }.orElse { _ ->
            // Offline or Twitch down: work with what is known.
        }
    }

    companion object {
        private const val WORK_NAME = "emote-precache"
        const val PERIOD_HOURS = 6L
        const val CHANNELS_PER_RUN = 6
        const val IMAGES_PER_CHANNEL = 300
        const val IMAGES_PER_RUN = 1_200

        /** Schedules ([enabled]) or cancels the periodic job; [wifiOnly] picks the network it waits for. */
        fun schedule(context: Context, enabled: Boolean, wifiOnly: Boolean) {
            val wm = WorkManager.getInstance(context)
            if (!enabled) {
                wm.cancelUniqueWork(WORK_NAME)
                return
            }
            val request = PeriodicWorkRequestBuilder<EmoteCacheWorker>(PERIOD_HOURS, TimeUnit.HOURS)
                .setConstraints(BackgroundDownloads.constraintsFor(wifiOnly))
                .setBackoffCriteria(BackoffPolicy.LINEAR, 30, TimeUnit.MINUTES)
                .build()
            // UPDATE keeps the schedule and applies new constraints (the Wi-Fi setting) to the existing job.
            wm.enqueueUniquePeriodicWork(WORK_NAME, ExistingPeriodicWorkPolicy.UPDATE, request)
        }
    }
}

/** Keeps [EmoteCacheWorker] scheduled to match Settings (pre-loading on/off, Wi-Fi only). Idempotent. */
@Singleton
class EmoteCacheScheduler @Inject constructor(
    @ApplicationContext private val context: Context,
    private val prefs: EmotePrefs,
    private val background: BackgroundDownloads,
    @AppScope private val scope: CoroutineScope,
) {
    private val started = AtomicBoolean(false)

    fun ensureStarted() {
        if (!started.compareAndSet(false, true)) return
        scope.launch {
            combine(prefs.precache, background.wifiOnly) { on, wifiOnly -> on to wifiOnly }.collect { (on, wifiOnly) ->
                runCatching { EmoteCacheWorker.schedule(context, on, wifiOnly) }
            }
        }
    }
}
