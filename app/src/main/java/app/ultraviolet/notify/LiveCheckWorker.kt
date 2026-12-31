package app.ultraviolet.notify

import android.app.NotificationManager
import android.content.Context
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.hilt.work.HiltWorker
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import app.ultraviolet.debug.DebugLog
import app.ultraviolet.twitch.catching
import app.ultraviolet.twitch.orElse
import app.ultraviolet.R
import app.ultraviolet.channels.ChannelDirectory
import app.ultraviolet.channels.SavedChannels
import app.ultraviolet.session.SessionStore
import app.ultraviolet.session.SessionState
import app.ultraviolet.settings.SettingsStore
import app.ultraviolet.twitch.helix.HelixClient
import app.ultraviolet.twitch.helix.Stream
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import kotlinx.coroutines.flow.first
import java.util.concurrent.TimeUnit

/** The live streams of the channels [userId] follows (null: a guest) and of the saved ones, each once. */
internal suspend fun liveNow(helix: HelixClient, directory: ChannelDirectory, savedChannels: SavedChannels, userId: String?): List<Stream> {
    val followed = userId?.let { helix.getAllFollowedStreams(it) }.orEmpty()
    val saved = directory.liveStreams(savedChannels.current().map { it.id })
    return (followed + saved).distinctBy { it.userId }
}

/**
 * Checks every 15-120 minutes (Settings; 15 is Android's minimum) which followed or saved channels went live and posts
 * a notification for each (saved ones also without an account). One batched request per 100 channels, only with a
 * network and not on low battery; no alarms, wake locks, foreground service or push service, so Android batches it
 * with other apps' work and Doze delays it further. No server involved, so notifications can be up to one interval
 * late (more in Doze). Quiet hours, muted and favorite channels and the other rules: see [NotificationPrefs] and
 * [GoLiveFilter].
 */
@HiltWorker
class LiveCheckWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted params: WorkerParameters,
    private val session: SessionStore,
    private val helix: HelixClient,
    private val settings: SettingsStore,
    private val directory: ChannelDirectory,
    private val savedChannels: SavedChannels,
    private val notificationPrefs: NotificationPrefs,
    private val liveSeen: app.ultraviolet.channels.LiveSeen,
    private val mutedChannels: app.ultraviolet.channels.MutedChannels,
    private val streamAlerts: StreamAlerts,
    private val notifications: StreamNotifications,
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        if (!settings.goLiveNotifications.first()) return Result.success()
        val notify = notificationPrefs.current()
        // Turned on with the default interval (Settings' switch), or changed while off: follow the chosen one.
        if (inputData.getInt(KEY_INTERVAL, notify.intervalMinutes) != notify.intervalMinutes) {
            schedule(applicationContext, true, notify.intervalMinutes)
        }
        val quiet = notify.inQuietHours()
        if (quiet && notify.quietMode == QuietMode.NoChecks) {
            DebugLog.log("live-check", "Skipped: quiet hours")
            return Result.success()
        }
        val state = session.state.first { it !is SessionState.Loading }
        val account = (state as? SessionState.LoggedIn)?.account
        if (account == null && state != SessionState.Guest) return Result.success()
        val streams = catching { liveNow(helix, directory, savedChannels, account?.userId) }.orElse { e ->
            // A few tries close together, then the next regular check. WorkManager waits longer after every retry
            // (up to 5 hours) and a periodic job in retry doesn't run on its interval: retried without end, the
            // first check after a long outage (Twitch down, no DNS, the data saver cutting mobile data) could
            // be hours away.
            val again = runAttemptCount < MAX_RETRIES
            DebugLog.error("live-check", "Check failed (${DebugLog.kind(e)}), " + if (again) "retrying soon" else "left to the next check")
            return if (again) Result.retry() else Result.success()
        }
        runCatching { liveSeen.record(streams) } // for pre-loading emotes of channels live in the last 7 days
        // The "Live now" widget, if placed: it shows the same streams, so it gets them from here (no second request).
        runCatching { app.ultraviolet.widget.LiveWidget.showFresh(applicationContext, streams) }
        // The channels remembered as live are one account's follows (or, without one, the saved channels): after
        // another account logged in, or a guest did, they are no baseline. Checked against them, everything that
        // account follows and is live would be announced as having just gone live.
        val owner = account?.userId ?: NotificationPrefs.GUEST_OWNER
        val lastOwner = notificationPrefs.knownLiveOwner()
        val known = settings.knownLive().takeIf { lastOwner == null || lastOwner == owner }
        val nowLive = streams.map { it.userId }.toSet()
        suspend fun rememberLive() {
            settings.setKnownLive(nowLive)
            if (lastOwner != owner) notificationPrefs.setKnownLiveOwner(owner)
        }
        if (known == null) { // first check (also for this account): just remember who is live already
            rememberLive()
            // The alerts too: their memory of what matched outlives the switch being off, and what matches now
            // would otherwise all be announced at once, as the old news this first check is there to hold back.
            alerts(streams, quiet = true)
            return Result.success()
        }

        val hidden = mutedChannels.current() // Mute: no notifications either
        val newlyLive = streams.filter { it.userId !in known }
        val nowMillis = System.currentTimeMillis()
        val pick = GoLiveFilter.pick(newlyLive, notify, hidden, quiet, notificationPrefs.lastNotified(), nowMillis)
        val shown = pick.show
        DebugLog.log(
            "live-check",
            "${streams.size} live, ${newlyLive.size} new, ${shown.size} to show" + if (quiet) " (quiet hours)" else "",
        )
        val notifying = shown.isNotEmpty() && canNotify()
        // Favorites first, so they are among the single ones when many go live at once.
        val single = shown.sortedByDescending { it.userId in pick.favorites }.take(MAX_SINGLE)
        // Before anything is remembered: Android may stop the check while they load, and the next one has to find these
        // streams new again.
        val pictures = if (notifying) notifications.pictures(single) else emptyMap()
        rememberLive()
        if (notifying) {
            ensureNotificationChannel(applicationContext, CHANNEL_ID, R.string.notify_channel_name)
            if (pick.favorites.isNotEmpty()) ensureFavoritesChannel(applicationContext)
            runCatching { notificationPrefs.recordNotified(shown.map { it.userId }, nowMillis) }
            val nm = NotificationManagerCompat.from(applicationContext)
            single.forEach { s ->
                val channel = if (s.userId in pick.favorites) FAVORITES_CHANNEL_ID else CHANNEL_ID
                val title = applicationContext.getString(R.string.notify_is_live, s.userName)
                @Suppress("MissingPermission")
                nm.notify(s.userId.hashCode(), notifications.build(channel, title, s, pictures[s.userId]).setGroup(GROUP).build())
            }
            if (shown.size > MAX_SINGLE) {
                @Suppress("MissingPermission")
                nm.notify(
                    SUMMARY_ID,
                    NotificationCompat.Builder(applicationContext, CHANNEL_ID)
                        .setSmallIcon(R.drawable.ic_notification)
                        .setContentTitle(applicationContext.resources.getQuantityString(R.plurals.notify_many_live, shown.size, shown.size))
                        .setContentText(shown.joinToString { it.userName })
                        .setGroup(GROUP)
                        .setGroupSummary(true)
                        .setAutoCancel(true)
                        .build(),
                )
            }
        }
        // After the go-live ones: an alert replaces the same channel's go-live notification (it says more).
        alerts(streams, quiet)
        return Result.success()
    }

    /** Category and title alerts (StreamAlerts.kt), with their own memory of what matched. */
    private suspend fun alerts(streams: List<app.ultraviolet.twitch.helix.Stream>, quiet: Boolean) {
        runCatching { streamAlerts.check(streams, mutedChannels.current(), silent = quiet || !canNotify()) }
            .onFailure { DebugLog.error("live-check", "Alerts failed (${DebugLog.kind(it)})") }
    }

    private fun canNotify(): Boolean = canPostNotifications(applicationContext)

    companion object {
        private const val CHANNEL_ID = "go_live"
        const val FAVORITES_CHANNEL_ID = "go_live_favorites"
        private const val GROUP = "go_live"
        private const val SUMMARY_ID = 1
        private const val MAX_SINGLE = 5
        private const val WORK_NAME = "live-check"
        private const val KEY_INTERVAL = "interval"
        /** Retries of a failed check (30 s, 1 min and 2 min after it) before it is left to the next regular one. */
        private const val MAX_RETRIES = 3

        /** Favorite channels going live: heads-up by default; its sound can be set apart in Android's settings. */
        fun ensureFavoritesChannel(context: Context) =
            ensureNotificationChannel(context, FAVORITES_CHANNEL_ID, R.string.notify_favorites_channel_name, NotificationManager.IMPORTANCE_HIGH)

        /**
         * Starts or stops the periodic check. With [intervalMinutes] the schedule is replaced (interval changed);
         * without, a running schedule is kept and a new one starts with the default, which the first run corrects.
         */
        fun schedule(context: Context, enabled: Boolean, intervalMinutes: Int? = null) {
            val wm = WorkManager.getInstance(context)
            if (!enabled) {
                wm.cancelUniqueWork(WORK_NAME)
                return
            }
            val minutes = (intervalMinutes ?: NotifyPrefs.DEFAULT_INTERVAL).coerceAtLeast(15).toLong()
            val request = PeriodicWorkRequestBuilder<LiveCheckWorker>(minutes, TimeUnit.MINUTES)
                .setConstraints(
                    Constraints.Builder()
                        .setRequiredNetworkType(NetworkType.CONNECTED)
                        .setRequiresBatteryNotLow(true)
                        .build(),
                )
                .setInputData(workDataOf(KEY_INTERVAL to minutes.toInt()))
                .build()
            val policy = if (intervalMinutes != null) ExistingPeriodicWorkPolicy.UPDATE else ExistingPeriodicWorkPolicy.KEEP
            wm.enqueueUniquePeriodicWork(WORK_NAME, policy, request)
        }
    }
}
