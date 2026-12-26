package app.ultraviolet.streaks

import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.annotation.OptIn
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import app.ultraviolet.R
import app.ultraviolet.debug.DebugLog
import app.ultraviolet.language.AppLanguage
import app.ultraviolet.notify.ensureNotificationChannel
import app.ultraviolet.playback.ResilientLoadErrorPolicy
import app.ultraviolet.twitch.playback.VideoPlaybackResolver
import dagger.hilt.android.AndroidEntryPoint
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Settings › Watch streak › "Save missed streaks by themselves" (and the auto-lurk): when StreakWorker finds that a
 * listed channel's stream was missed, this plays its past broadcast in the background, muted and in the lowest
 * quality, for [StreakStatus.SAVE_WATCH_MS] (Twitch asks for 5 minutes of it within 24 hours), then stops; without a
 * past broadcast, one whole clip of that stream (Twitch counts clips of the missed stream too; one is taken to be
 * enough). Twitch is told of it as by its own player ([ReplayReporter]). When it can't save it, the next check tells the user.
 *
 * It is a [BackgroundPlayer] like the background lurk: it takes one of Twitch's two lanes, under the same rules (the
 * battery optimisation exemption, not on low battery, in battery saver or on a network the user keeps background
 * data off). Whether Twitch counts a video played this way isn't documented, so the
 * Following page shows it as "saving" until Twitch's count confirms it.
 */
@Singleton
class StreakSaver @Inject constructor(
    @ApplicationContext private val context: Context,
    private val player: BackgroundPlayer,
) {
    /** The channel whose missed stream is being saved right now (null: none); StreakWorker leaves that one to the save. */
    @Volatile
    var savingChannel: String? = null
        private set

    /** From StreakWorker: starts saving the missed [streamId] of [channelId] ([login]) with [target] if everything allows it ([name]: for its notification). */
    suspend fun tryStart(channelId: String, login: String, name: suspend () -> String, streamId: String, target: SaveTarget): Boolean {
        val block = player.blocked()
        if (block != null || !player.claim(BackgroundPlayer.SAVE_KEY, BackgroundPlayer.Owner.StreakSave)) {
            DebugLog.log(TAG, "Streak save not started: ${player.reason(block)}")
            return false
        }
        savingChannel = channelId
        val title = try {
            name() // looked up only now that the save starts
        } catch (e: Throwable) {
            ended()
            throw e
        }
        val intent = Intent(context, StreakSaveService::class.java)
            .putExtra(EXTRA_CHANNEL, channelId).putExtra(EXTRA_LOGIN, login).putExtra(EXTRA_NAME, title)
            .putExtra(EXTRA_STREAM, streamId).putExtra(EXTRA_VIDEO, target.encode())
        // Claimed first: the service may end (ended()) before startForegroundService returns here.
        return runCatching { ContextCompat.startForegroundService(context, intent) }
            .onFailure {
                ended()
                DebugLog.warn(TAG, "Streak save not started: ${it.javaClass.simpleName}")
            }
            .isSuccess
    }

    internal fun ended() {
        savingChannel = null
        player.release(BackgroundPlayer.SAVE_KEY)
    }

    internal companion object {
        const val TAG = "streaks"
        const val EXTRA_CHANNEL = "channel"
        const val EXTRA_LOGIN = "login"
        const val EXTRA_NAME = "name"
        const val EXTRA_STREAM = "stream"
        const val EXTRA_VIDEO = "video"
        const val ACTION_STOP = "app.ultraviolet.streaks.STOP_SAVE"
    }
}

/** Plays one past broadcast muted for [StreakStatus.SAVE_WATCH_MS], or one clip of the stream to its end (see [StreakSaver]). */
@OptIn(UnstableApi::class)
@AndroidEntryPoint
class StreakSaveService : Service() {
    @Inject lateinit var resolver: VideoPlaybackResolver
    @Inject lateinit var http: OkHttpClient
    @Inject lateinit var streaks: WatchStreaks
    @Inject lateinit var saver: StreakSaver
    @Inject lateinit var reporter: ReplayReporter

    private val scope = MainScope()
    private var player: ExoPlayer? = null
    private var job: Job? = null

    /** Stop was tapped on the notification: that stream isn't saved again. */
    private var stoppedByUser = false

    /** The running save's channel and kind, for its notification: a start ignored while it runs doesn't change them. */
    private var shownName = ""
    private var shownClip = false

    override fun attachBaseContext(newBase: Context) = super.attachBaseContext(AppLanguage.wrap(newBase))

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val encoded = intent?.getStringExtra(StreakSaver.EXTRA_VIDEO)
        val name = intent?.getStringExtra(StreakSaver.EXTRA_NAME).orEmpty()
        val login = intent?.getStringExtra(StreakSaver.EXTRA_LOGIN).orEmpty()
        val channelId = intent?.getStringExtra(StreakSaver.EXTRA_CHANNEL)
        val streamId = intent?.getStringExtra(StreakSaver.EXTRA_STREAM)
        if (intent?.action == StreakSaver.ACTION_STOP) {
            DebugLog.log(StreakSaver.TAG, "Streak save stopped from its notification")
            stoppedByUser = true
            // The save's end notes it and stops the service.
            job?.cancel() ?: stopSelf()
            return START_NOT_STICKY
        }
        // Foreground first: Android wants it within seconds of the start, also when the service ends right away.
        val type = if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK else 0
        val target = encoded?.let(SaveTarget::decode)
        if (job == null) {
            shownName = name
            shownClip = target is SaveTarget.Clips
        }
        val started = runCatching { ServiceCompat.startForeground(this, NOTIFICATION_ID, notification(shownName, shownClip), type) }
        if (job != null) return START_NOT_STICKY // one at a time: the running save goes on
        if (started.isFailure || encoded == null || target == null) {
            scope.launch(NonCancellable) {
                markFailed(channelId, streamId)
                stopSelf()
            }
            return START_NOT_STICKY
        }
        job = scope.launch {
            var saved = false
            try {
                // Noted as not saved before it plays: if the app's process ends meanwhile (Android, an update, a
                // crash), the next check still finds it and tries again or tells the user, instead of taking the
                // save as under way for good. The mark goes once it played through (WatchStreaks.vodWatched).
                markFailed(channelId, streamId)
                val p = mutedPlayer(this@StreakSaveService, DefaultMediaSourceFactory(OkHttpDataSource.Factory(http)).setLoadErrorHandlingPolicy(ResilientLoadErrorPolicy()))
                player = p
                val watched = when (target) {
                    is SaveTarget.Vod -> reporter.during(login, target.videoId, null, p) { playVod(p, target.videoId) }
                    is SaveTarget.Clips -> playClip(p, login, target.slugs)
                }
                saved = watched && streaks.vodWatched(encoded)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                DebugLog.warn(StreakSaver.TAG, "Streak save: no video (${e.javaClass.simpleName})")
            } finally {
                // Not saved (failed or timed out): the next check tries again or notifies the user. Stopped by the
                // user, who knows of it: done with. Written before the service stops: Android may end the process
                // right after.
                if (!saved) withContext(NonCancellable) {
                    if (stoppedByUser && channelId != null && streamId != null) runCatching { streaks.setMissedTold(channelId, streamId) }
                    else markFailed(channelId, streamId)
                }
                stopSelf()
            }
        }
        return START_NOT_STICKY
    }

    /**
     * Plays past broadcast [videoId] for [StreakStatus.SAVE_WATCH_MS]: only time it actually played counts (buffering
     * and errors don't); an error (a lost connection) is tried again after a pause, a few times in a row. Given up after a while. True when
     * it played that long.
     */
    private suspend fun playVod(p: ExoPlayer, videoId: String): Boolean {
        p.setMediaItem(MediaItem.Builder().setUri(resolver.video(videoId).url).setMimeType(MimeTypes.APPLICATION_M3U8).build())
        p.prepare()
        p.playWhenReady = true
        var played = 0L
        var errors = 0
        withTimeoutOrNull(StreakStatus.SAVE_WATCH_MS * 3) {
            while (played < StreakStatus.SAVE_WATCH_MS) {
                delay(TICK_MS)
                if (p.isPlaying) {
                    played += TICK_MS
                    errors = 0
                }
                if (p.playerError != null) {
                    if (++errors > MAX_ERRORS) break
                    delay(RETRY_PAUSE_MS)
                    p.prepare() // goes on where it stopped
                }
            }
        }
        val done = played >= StreakStatus.SAVE_WATCH_MS
        if (done) DebugLog.log(StreakSaver.TAG, "Streak save: past broadcast played ${played / 60_000} min")
        else DebugLog.warn(StreakSaver.TAG, "Streak save: played only ${played / 1000} s (${p.playerError?.errorCodeName ?: "timeout"})")
        return done
    }

    /**
     * Plays the missed stream's clips ([slugs]) one at a time, its smallest file, until one has played to its end
     * ([StreakStatus.clipWatched]): one whole clip is taken to be enough. True when one was.
     */
    private suspend fun playClip(p: ExoPlayer, login: String, slugs: List<String>): Boolean {
        for (slug in slugs) {
            val clip = app.ultraviolet.twitch.catching { resolver.clip(slug) }.getOrNull() ?: continue
            val url = clip.qualities.minByOrNull { it.height }?.url ?: continue
            p.setMediaItem(MediaItem.fromUri(url))
            p.prepare()
            p.playWhenReady = true
            var played = 0L
            var errors = 0
            reporter.during(login, clip.id, slug, p) {
                withTimeoutOrNull(CLIP_TIMEOUT_MS) {
                    while (p.playbackState != Player.STATE_ENDED) {
                        delay(TICK_MS)
                        if (p.isPlaying) played += TICK_MS
                        if (p.playerError != null) {
                            if (++errors > MAX_ERRORS) break
                            delay(RETRY_PAUSE_MS)
                            p.prepare()
                        }
                    }
                }
            }
            val ended = p.playbackState == Player.STATE_ENDED
            if (ended && StreakStatus.clipWatched(played, p.duration)) {
                DebugLog.log(StreakSaver.TAG, "Streak save: clip of the missed stream played to its end (${played / 1000} s)")
                return true
            }
            DebugLog.warn(StreakSaver.TAG, "Streak save: clip not played through (${played / 1000} s, ${p.playerError?.errorCodeName ?: if (ended) "skipped" else "timeout"})")
            p.stop()
        }
        return false
    }

    private suspend fun markFailed(channelId: String?, streamId: String?) {
        if (channelId != null && streamId != null) runCatching { streaks.setSaveFailed(channelId, streamId) }
    }

    override fun onDestroy() {
        player?.release()
        player = null
        scope.cancel()
        saver.ended()
        StreakWorker.runSoon(this) // the background player is free: the next lurk or save, or the user told
        super.onDestroy()
    }

    private fun notification(name: String, clip: Boolean): android.app.Notification {
        ensureNotificationChannel(this, CHANNEL_ID, R.string.streak_save_channel_name, NotificationManager.IMPORTANCE_LOW)
        val stop = PendingIntent.getService(
            this, 0,
            Intent(this, StreakSaveService::class.java).setAction(StreakSaver.ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(getString(R.string.streak_save_notify_title, name))
            .setContentText(getString(if (clip) R.string.streak_save_notify_text_clip else R.string.streak_save_notify_text))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .addAction(0, getString(R.string.autolurk_notify_stop), stop)
            .build()
    }

    private companion object {
        const val CHANNEL_ID = "streak_save"
        const val NOTIFICATION_ID = 7178
        const val TICK_MS = 1_000L
        /** A clip lasts a minute at most: given up after three (buffering included). */
        const val CLIP_TIMEOUT_MS = 3 * 60_000L
        /** The pause after a playback error (a lost connection, mostly) before the video goes on. */
        const val RETRY_PAUSE_MS = 10_000L
        /** Errors in a row before a past broadcast is given up (or the next clip is played). */
        const val MAX_ERRORS = 5
    }
}

/**
 * What [StreakSaveService] plays to save a missed streak: the stream's past broadcast ([Vod]), or its clips
 * ([Clips], where Twitch keeps no past broadcast). Stored as [encode] (WatchStreaks.startSaving).
 */
sealed interface SaveTarget {
    data class Vod(val videoId: String) : SaveTarget
    data class Clips(val slugs: List<String>) : SaveTarget

    fun encode(): String = when (this) {
        is Vod -> videoId
        is Clips -> CLIPS + slugs.joinToString(",")
    }

    /** [id] (a past broadcast's ID or a clip's slug) is what this has the user watch. */
    fun covers(id: String): Boolean = when (this) {
        is Vod -> videoId == id
        is Clips -> id in slugs
    }

    /** The page that opens it in the app (the missed-stream notification): the video, or the first clip. */
    fun url(login: String): String = when (this) {
        is Vod -> "https://www.twitch.tv/videos/$videoId"
        is Clips -> "https://www.twitch.tv/$login/clip/${slugs.first()}"
    }

    companion object {
        private const val CLIPS = "clips:"

        fun decode(v: String): SaveTarget? = when {
            v.startsWith(CLIPS) -> v.removePrefix(CLIPS).split(',').filter { it.isNotBlank() }.takeIf { it.isNotEmpty() }?.let(::Clips)
            v.isNotBlank() -> Vod(v)
            else -> null
        }
    }
}
