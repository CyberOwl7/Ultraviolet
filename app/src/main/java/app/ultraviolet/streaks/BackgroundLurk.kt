package app.ultraviolet.streaks

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import android.text.format.DateFormat
import androidx.annotation.OptIn
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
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
import app.ultraviolet.channels.ChannelDirectory
import app.ultraviolet.debug.DebugLog
import app.ultraviolet.di.AppScope
import app.ultraviolet.drops.DropsPrefs
import app.ultraviolet.live.LiveExtrasPrefs
import app.ultraviolet.live.LiveStreamEvents
import app.ultraviolet.live.RaidJoiner
import app.ultraviolet.notify.ensureNotificationChannel
import app.ultraviolet.playback.NetworkMonitor
import app.ultraviolet.playback.ResilientLoadErrorPolicy
import app.ultraviolet.playback.ResolvedStream
import app.ultraviolet.playback.StreamSource
import app.ultraviolet.session.SessionStore
import app.ultraviolet.session.WebLoginStore
import app.ultraviolet.settings.SettingsStore
import app.ultraviolet.twitch.catching
import app.ultraviolet.twitch.helix.Stream
import app.ultraviolet.twitch.orElse
import app.ultraviolet.twitch.playback.PlaybackResolver
import app.ultraviolet.ui.chat.DismissedBanners
import app.ultraviolet.ui.live.watchRaids
import dagger.hilt.android.AndroidEntryPoint
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import java.util.Date
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The background lurk (Settings › Watch streak › Auto-lurk, or the home screen's menu): StreakWorker picks live
 * streams ([LurkPlan]) and this plays each in a player of its own, muted and in the lowest quality, up to
 * [LurkPlan.MAX_CONCURRENT] at once (Twitch credits two channels at a time; the user's own stream in the app takes
 * one, see [BackgroundPlayer]). A stream counts as watched once its picture has moved for
 * [WatchStreaks.WATCHED_AFTER_MS]; each minute it moved is reported to Twitch like the main player's
 * ([WatchReporter.track]). A lurk for the streak ends once it counts ([LurkPlan.STREAK_LURK_MS] played), a
 * lurk by turns after the chosen time; then the check runs again at once for the next one.
 *
 * The players are the lurk's own, not the app's: the user can watch something else in the app meanwhile. Opening a
 * lurked channel in the app hands it over (that lurk ends, the app's player has it). [LurkService] keeps the process
 * in the foreground while any lurk plays.
 *
 * Android 12+ lets an app start playback from the background only with a documented exemption; this needs the user to
 * have excluded the app from battery optimisation ([AutoLurk.exempt]), unless the app is on screen. Without it, or
 * when anything in [AutoLurk.blocked] says no, nothing starts and the usual reminder is posted.
 */
@OptIn(UnstableApi::class)
@Singleton
class BackgroundLurk @Inject constructor(
    @ApplicationContext private val context: Context,
    private val autoLurk: AutoLurk,
    private val streaks: WatchStreaks,
    private val player: BackgroundPlayer,
    private val resolver: PlaybackResolver,
    private val settings: SettingsStore,
    private val webLogin: WebLoginStore,
    private val http: OkHttpClient,
    private val reporter: WatchReporter,
    private val network: NetworkMonitor,
    private val dropsPrefs: DropsPrefs,
    private val creatorSupport: CreatorSupport,
    private val streamEvents: LiveStreamEvents,
    private val liveExtras: LiveExtrasPrefs,
    private val raidJoiner: RaidJoiner,
    private val dismissed: DismissedBanners,
    private val account: SessionStore,
    private val directory: ChannelDirectory,
    @AppScope private val scope: CoroutineScope,
) {
    data class Session(
        val channelId: String,
        val login: String,
        val name: String,
        val streamId: String,
        val endsAt: Long,
        val purpose: LurkPurpose = LurkPurpose.Streak,
        val startedAt: Long = System.currentTimeMillis(),
        /** What the lurk is for within its purpose: the drops campaign's ID for [LurkPurpose.Drops]. */
        val tag: String? = null,
        /** Watched before without Twitch's count moving: this lurk is the stream's one re-check, once it counts. */
        val recheck: Boolean = false,
    )

    /** A lurk playing: its [session], [stream] and player; [stop] set when it is to end now. */
    private class Lane(val session: Session, val stream: Stream, val exo: ExoPlayer) {
        @Volatile var stop = false
        /** Stopped by the app ([stop]), not the user: the next check runs at once. */
        @Volatile var restart = false
        /** Going along with a raid whose countdown runs: the lurk stays until it goes. */
        @Volatile var raidAhead = false
        /** The channel raided from here, to go on in; null: none, or gone on already. */
        @Volatile var raided: String? = null
    }

    /** Main thread only. */
    private val lanes = LinkedHashMap<String, Lane>()

    private val _sessions = MutableStateFlow<List<Session>>(emptyList())
    /** The lurks playing now (none: empty). */
    val sessions: StateFlow<List<Session>> = _sessions.asStateFlow()

    private val failed = FailedStreams()

    /** Streams not to lurk now: their playback failed a little while ago. */
    fun failedStreams(): Set<String> = failed.paused(System.currentTimeMillis())

    /**
     * [streamId] isn't tried again for a while ([FailedStreams]). With its streak still to keep, a check is set for the
     * end of that pause: the regular one can be 15 minutes away, or much longer while the phone sleeps.
     */
    private fun pause(streamId: String, streakToKeep: Boolean = false) {
        val pause = failed.failed(streamId, streakToKeep, System.currentTimeMillis())
        if (!streakToKeep) return
        DebugLog.log(TAG, "Auto-lurk: trying that stream again in ${pause / 60_000} min")
        val retry = PendingIntent.getBroadcast(
            context, streamId.hashCode(),
            Intent(context, LurkRetryReceiver::class.java)
                .putExtra(LurkRetryReceiver.STREAM_ID, streamId)
                .putExtra(LurkRetryReceiver.TRIES, failed.tries(streamId)),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        // An alarm, not delayed work: that doesn't wake a sleeping phone.
        context.getSystemService(AlarmManager::class.java)
            .setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, SystemClock.elapsedRealtime() + pause + RETRY_MARGIN_MS, retry)
    }

    /** From [LurkRetryReceiver]: the pause of [streamId] is over, after [tries] failures. */
    internal fun retryNow(streamId: String, tries: Int) {
        failed.restore(streamId, tries, System.currentTimeMillis())
        StreakWorker.runSoon(context)
    }

    /** Whether the streak of [s]'s stream is still to keep when its lurk fails; [counted]: it was watched in this lurk. */
    private suspend fun streakToKeep(s: Session, counted: Boolean): Boolean = !counted && when (s.purpose) {
        LurkPurpose.Streak -> true
        // The user's own lurk, or a raid's: the check goes on with it if it is on a list and not watched yet.
        LurkPurpose.User, LurkPurpose.Raid -> streaks.prefs.first().allChannels.any { it.id == s.channelId } && streaks.watched(s.channelId)?.streamId != s.streamId
        LurkPurpose.Balance, LurkPurpose.Drops -> false
    }

    /** The lurks playing now, for [LurkPlan.slotFor]. */
    fun running(): List<RunningLurk> = _sessions.value.map { RunningLurk(it.channelId, it.purpose) }

    /**
     * From StreakWorker: starts lurking in [stream] for [purpose] if everything allows it, ending the lurks in [replace]
     * (channel IDs, see [LurkPlan.slotFor]) first. [creatorSupport]: a lurk for creator support, which doesn't need the
     * auto-lurk switch on (everything else in [AutoLurk.blocked] still applies). [recheck]: see [Session.recheck].
     * True when it plays.
     */
    suspend fun tryStart(
        stream: Stream,
        purpose: LurkPurpose,
        replace: List<String> = emptyList(),
        creatorSupport: Boolean = false,
        tag: String? = null,
        recheck: Boolean = false,
    ): Boolean {
        val prefs = autoLurk.current().let { if (creatorSupport) it.copy(enabled = true) else it }
        var resolved: ResolvedStream? = null
        if (replace.isNotEmpty()) {
            // Only the lanes being full may stand in the way: anything else leaves the running lurk playing.
            val block = player.blocked(prefs.enabled)
            if (block != null && block != LurkBlock.AlreadyLurking && block != LurkBlock.AppInUse) return false
            // Found first: a stream that can't be played doesn't cut the running lurk short.
            resolved = resolve(stream, pauseFor = purpose) ?: return false
            val why = when (purpose) {
                LurkPurpose.Streak -> "a stream whose streak is still to keep"
                LurkPurpose.Drops -> "a stream that earns drops"
                LurkPurpose.Balance -> "a priority stream"
                LurkPurpose.User -> "a stream the user picked"
                LurkPurpose.Raid -> "a raided stream"
            }
            DebugLog.log(TAG, "Auto-lurk: making way for $why")
            if (!end(replace)) {
                StreakWorker.runSoon(context)
                return false
            }
        }
        val started = startNow(stream, purpose, prefs, resolved, tag, recheck)
        // A lurk ended for this one and nothing took its place: looked at again now, not in 15 minutes.
        if (!started && replace.isNotEmpty()) StreakWorker.runSoon(context)
        return started
    }

    /**
     * The user asked to lurk in [stream] (a go-live notification's Lurk): plays it until they stop it or it is over,
     * in place of a lurk the app started by itself when no lane is free. Neither auto-lurk's switch nor its rules for
     * battery and Wi-Fi are asked, and Android allows the start for the moments after the tap.
     */
    suspend fun startByUser(stream: Stream): UserLurk {
        if (_sessions.value.any { it.channelId == stream.userId && it.purpose == LurkPurpose.User }) return UserLurk.Already
        if (player.userHas(stream.userLogin)) return UserLurk.Watching
        val slot = LurkPlan.slotForUser(stream.userId, running(), player.free()) ?: return UserLurk.Full
        // Found first: a stream that can't be played doesn't cut a running lurk short.
        val resolved = resolve(stream) ?: return UserLurk.Failed
        var started = false
        try {
            if (slot is LurkSlot.Replace && !end(slot.channelIds)) return UserLurk.Failed
            val key = BackgroundPlayer.lurkKey(stream.userId)
            if (!player.claim(key, BackgroundPlayer.Owner.Lurk)) return UserLurk.Full
            try {
                started = withContext(Dispatchers.Main) { play(stream, autoLurk.current(), LurkPurpose.User, resolved, tag = null, recheck = false) }
            } finally {
                if (!started) player.release(key)
            }
        } finally {
            // A lurk ended for this one and nothing took its place (also when the time for it ran out): the check goes
            // on with it now, not in 15 minutes.
            if (!started && slot is LurkSlot.Replace) StreakWorker.runSoon(context)
        }
        return if (started) UserLurk.Started else UserLurk.Failed
    }

    /** Ends the lurks in [channelIds] to make room; false when they didn't end in time. */
    private suspend fun end(channelIds: List<String>): Boolean {
        withContext(Dispatchers.Main) { channelIds.forEach { lanes[it]?.stop = true } }
        return withTimeoutOrNull(SWITCH_WAIT_MS) { _sessions.first { s -> s.none { it.channelId in channelIds } } } != null
    }

    /** [tryStart] once a lane should be free: takes it and plays [stream] ([resolved]: its playback, if had already). */
    private suspend fun startNow(
        stream: Stream,
        purpose: LurkPurpose,
        prefs: AutoLurkPrefs,
        resolved: ResolvedStream?,
        tag: String?,
        recheck: Boolean,
    ): Boolean {
        val block = player.blocked(prefs.enabled)
        if (block != null) {
            if (block != LurkBlock.Off) DebugLog.log(TAG, "Auto-lurk not started: ${player.reason(block)}")
            return false
        }
        val key = BackgroundPlayer.lurkKey(stream.userId)
        if (!player.claim(key, BackgroundPlayer.Owner.Lurk)) {
            DebugLog.log(TAG, "Auto-lurk not started: ${player.reason(null)}")
            return false
        }
        var started = false
        try {
            val r = resolved ?: resolve(stream, pauseFor = purpose) ?: return false
            started = withContext(Dispatchers.Main) { play(stream, prefs, purpose, r, tag, recheck) }
        } finally {
            // Not playing (failed, or cancelled before it started): the lane is free again.
            if (!started) player.release(key)
        }
        return started
    }

    /** [stream]'s playback, or null (logged) when it can't be had; [pauseFor]: a lurk for that then leaves the stream alone for a while. */
    private suspend fun resolve(stream: Stream, pauseFor: LurkPurpose? = null): ResolvedStream? = catching {
        webLogin.awaitLoaded()
        StreamSource.resolve(stream.userLogin.lowercase(), resolver, settings.proxy.first(), webLogin.login.value, webLogin.benefits)
    }.orElse { e ->
        DebugLog.warn(TAG, "Auto-lurk: no stream (${e.javaClass.simpleName})")
        // The connection's fault, not the stream's: the next check may try it again. A lurk already playing retries by itself.
        val connection = !network.current().online || ResilientLoadErrorPolicy.isNetworkError(e)
        if (pauseFor != null && !connection) pause(stream.id, streakToKeep = pauseFor == LurkPurpose.Streak)
        null
    }

    private fun mediaItem(resolved: ResolvedStream): MediaItem =
        MediaItem.Builder().setUri(resolved.playback.masterPlaylistUrl).setMimeType(MimeTypes.APPLICATION_M3U8).build()

    /** Main thread, not suspending: plays [stream] in a player of its own and notes it as running. True when it plays. */
    private fun play(stream: Stream, prefs: AutoLurkPrefs, purpose: LurkPurpose, resolved: ResolvedStream, tag: String?, recheck: Boolean): Boolean {
        val login = stream.userLogin.lowercase()
        val wall = when (purpose) {
            LurkPurpose.Streak -> LurkPlan.STREAK_LURK_MAX_MS
            // Then the check runs again: the same channel goes on while it still earns (DropFarm).
            LurkPurpose.Drops -> FARM_LURK_MS
            LurkPurpose.Balance, LurkPurpose.Raid -> prefs.minutes * 60_000L
            LurkPurpose.User -> USER_LURK_MAX_MS
        }
        val session = Session(stream.userId, login, stream.userName, stream.id, System.currentTimeMillis() + wall, purpose, tag = tag, recheck = recheck)
        val exo = catching {
            // A lost connection is waited out instead of ending the lurk (see LurkRetry for real errors).
            mutedPlayer(context, DefaultMediaSourceFactory(OkHttpDataSource.Factory(http)).setLoadErrorHandlingPolicy(ResilientLoadErrorPolicy())).apply {
                setMediaItem(mediaItem(resolved))
                prepare()
                playWhenReady = true
            }
        }.orElse { e ->
            DebugLog.warn(TAG, "Auto-lurk: player not made (${e.javaClass.simpleName})")
            return false
        }
        val lane = Lane(session, stream, exo)
        lanes[stream.userId] = lane
        publish()
        // The first lurk starts the foreground service; later ones only update its notification.
        if (lanes.size == 1) {
            val ok = runCatching { ContextCompat.startForegroundService(context, Intent(context, LurkService::class.java)) }
                .onFailure { DebugLog.warn(TAG, "Auto-lurk: playback didn't start (${it.javaClass.simpleName})") }
                .isSuccess
            if (!ok) {
                lanes.remove(stream.userId)
                exo.release()
                publish()
                return false
            }
        } else {
            notifyUpdate()
        }
        DebugLog.log(TAG, "Auto-lurk started (${purpose.name.lowercase()}, ${lanes.size} of ${LurkPlan.MAX_CONCURRENT} lanes)")
        scope.launch(Dispatchers.Main) { run(lane) }
        return true
    }

    /**
     * The home menu's Start and the Quick Settings tile's: turns auto-lurk on and checks for a stream now. False (and
     * nothing changed) when no channel is picked for it and Drops › Farm drops is off too.
     */
    suspend fun turnOn(): Boolean {
        if (streaks.prefs.first().allChannels.isEmpty() && !dropsPrefs.current().farm) return false
        autoLurk.setEnabled(true)
        StreakWorker.schedule(context, true)
        StreakWorker.runSoon(context)
        return true
    }

    /** Turns auto-lurk off and ends the lurks playing now. */
    suspend fun turnOff() {
        autoLurk.setEnabled(false)
        stopAll(remember = false)
    }

    /**
     * Ends every lurk: the notification's Stop ([remember]: those streams aren't lurked again), or [turnOff]. A stream
     * whose streak is still to keep, on the watch streak list, only rests for [STOPPED_REST_MS] after a Stop: the
     * streak would be lost otherwise.
     */
    fun stopAll(remember: Boolean = true) {
        scope.launch(Dispatchers.Main) {
            val stopped = lanes.values.toList()
            stopped.forEach { it.stop = true }
            if (!remember) return@launch
            val streakIds = streaks.prefs.first().channels.map { it.id }.toSet()
            stopped.map { it.session }.forEach {
                // Whoever started it: the user's own lurk can be what keeps the streak too.
                val toKeep = it.purpose == LurkPurpose.Streak || streaks.watched(it.channelId)?.streamId != it.streamId
                if (it.channelId in streakIds && toKeep) {
                    streaks.setLurkResting(it.streamId, System.currentTimeMillis() + STOPPED_REST_MS)
                } else {
                    streaks.setLurkStopped(it.streamId)
                }
            }
        }
    }

    /** Ends the lurks for drops at once (Drops › Farm drops was turned off); the lane goes to whatever is next. */
    fun stopDrops() = _sessions.value.filter { it.purpose == LurkPurpose.Drops }.forEach { stop(it.channelId) }

    /** Ends the lurk in [channelId] (DropFarm: the channel doesn't earn the campaign's drops); the next check follows. */
    fun stop(channelId: String) {
        scope.launch(Dispatchers.Main) {
            lanes[channelId]?.let { it.stop = true; it.restart = true }
        }
    }

    /** Returns once the channel of [s] was taken off the list it is lurked from, or gets no more turns ([LurkPlan.stillPicked]). */
    private suspend fun awaitUnpicked(s: Session) {
        combine(streaks.prefs, creatorSupport.prefs) { lists, support ->
            val creator = support.enabled && s.channelId == CreatorSupport.CREATOR_ID
            LurkPlan.stillPicked(
                s.purpose,
                streakListed = lists.channels.any { it.id == s.channelId },
                lurkListed = lists.lurkChannels.any { it.id == s.channelId },
                creator = creator,
                turns = LurkPlan.takesTurns(lists.lurkPercent(s.channelId), priority = creator && support.priority),
            )
        }.first { picked -> !picked }
    }

    /**
     * The raids out of [lane]'s channel, until cancelled: with Follow raids on, Twitch counts the user in during the
     * countdown, and [Lane.raided] says where to go once the raid went.
     */
    private suspend fun hearRaids(lane: Lane) {
        val id = lane.session.channelId
        watchRaids(
            id, streamEvents.raids(id), liveExtras.followRaids, present = flowOf(true), dismissed,
            ownChannel = { account.account?.userId == id },
            onShown = { if (it == null) lane.raidAhead = false },
            onGoAlong = {
                lane.raidAhead = true
                raidJoiner.goAlong(it)
            },
            onFollow = {
                lane.raided = it
                lane.raidAhead = false
            },
        )
    }

    /** Main thread: goes on lurking in the channel [lane]'s raided, in its place. False when that can't be lurked now. */
    private suspend fun followRaid(lane: Lane): Boolean {
        val login = lane.raided?.lowercase() ?: return false
        lane.raided = null
        val purpose = LurkPlan.afterRaid(lane.session.purpose) ?: return false
        val stream = catching { directory.user(login)?.let { directory.stream(it) } }.orElse { null }
        if (stream == null) {
            DebugLog.log(TAG, "Auto-lurk: raid not followed, the raided channel's stream wasn't found")
            return false
        }
        if (stream.id in streaks.lurkStopped() || stream.id in failedStreams()) return false
        val resolved = resolve(stream) ?: return false
        val prefs = autoLurk.current()
        // Meanwhile stopped, or the raided channel opened in the app.
        if (lane.stop || player.userHas(login)) return false
        // This lurk's lane, and the service it keeps in the foreground: Android may not allow a new start from here.
        val from = BackgroundPlayer.lurkKey(lane.session.channelId)
        val to = BackgroundPlayer.lurkKey(stream.userId)
        if (!player.handOver(from, to)) return false // lurked already
        val plays = play(stream, prefs, purpose, resolved, tag = null, recheck = false)
        if (!plays) player.handOver(to, from)
        return plays
    }

    private enum class End { TimeUp, Watched, Stopped, TakenOver, Failed, StreamOver, Raided }

    /** Main thread: plays [lane] until it is done, counting the time its picture moved. */
    private suspend fun run(lane: Lane) {
        val s = lane.session
        var end = End.TimeUp
        var played = 0L
        var counted = false
        val retry = LurkRetry()
        // In an error the player lets the phone sleep, and the pauses before the next try would stand still with it.
        val awake = context.getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "ultraviolet:lurk-retry").apply { setReferenceCounted(false) }
        var failing = false
        // Its minutes are reported (and credited after what the user watches) by WatchReporter.
        val watch = reporter.track(s.login, { WatchReporter.RANK_LURK }, lane.stream) { lane.exo.isPlaying }
        val unpicked = scope.launch(Dispatchers.Main) {
            awaitUnpicked(s)
            DebugLog.log(TAG, "Auto-lurk: the channel was taken off the list, or its priority set to 0%")
            lane.stop = true
            lane.restart = true // the lane goes to the next stream
        }
        val raids = if (LurkPlan.afterRaid(s.purpose) == null) null else scope.launch(Dispatchers.Main) { hearRaids(lane) }
        // Whether the raided channel waits until this stream counts for its streak; null: no raid went yet.
        var streakFirst: Boolean? = null
        var still = 0L // how long the picture has stood since then
        try {
            while (System.currentTimeMillis() < s.endsAt || lane.raidAhead) {
                delay(TICK_MS)
                if (lane.stop) { end = End.Stopped; break }
                // The user opened this channel in the app: the stream is theirs now (the app's player has it).
                if (player.userHas(s.login)) { end = End.TakenOver; break }
                val exo = lane.exo
                if (lane.raided != null) {
                    val wait = streakFirst ?: streakToKeep(s, counted).also { streakFirst = it }
                    still = if (exo.isPlaying) 0L else still + TICK_MS
                    // A raid usually ends the stream: then nothing more counts here.
                    val over = exo.playerError != null || exo.playbackState == Player.STATE_ENDED || still >= RAIDER_STILL_MS
                    if ((!wait || counted || over) && followRaid(lane)) { end = End.Raided; break }
                }
                if (exo.playerError != null) {
                    if (!failing) {
                        failing = true
                        awake.acquire(RETRY_AWAKE_MS)
                    }
                    val step = retry.onError(network.current().online, TICK_MS)
                    if (step == LurkRetry.Step.GiveUp) { end = End.Failed; break }
                    if (step == LurkRetry.Step.Wait) continue
                    DebugLog.warn(TAG, "Auto-lurk: playback error (${exo.playerError?.errorCodeName}), retrying")
                    if (step == LurkRetry.Step.Reload) {
                        // Not to be had now: the error stands, and the next try comes after its pause.
                        val fresh = withTimeoutOrNull(FRESH_STREAM_WAIT_MS) { resolve(lane.stream) } ?: continue
                        exo.setMediaItem(mediaItem(fresh))
                    }
                    exo.seekToDefaultPosition() // the live edge: the old position may be gone from the playlist
                    exo.prepare()
                    continue
                }
                // The stream is over (its playlist closed): nothing more plays here, so the lane, the service and
                // the notification aren't held until the lurk's time is up.
                if (exo.playbackState == Player.STATE_ENDED) { end = End.StreamOver; break }
                if (!exo.isPlaying) { retry.onStalled(network.current().online); continue }
                if (failing) {
                    failing = false
                    awake.release()
                }
                played += TICK_MS
                retry.onPlayed(TICK_MS)
                if (!counted && played >= WatchStreaks.WATCHED_AFTER_MS) {
                    counted = true
                    failed.forget(s.streamId)
                    scope.launch {
                        streaks.recordWatched(s.channelId, s.streamId)
                        // Only now: a lurk that ends before it counts leaves the stream to the next lurk or the reminder.
                        if (s.recheck) streaks.setRechecked(s.channelId, s.streamId)
                    }
                    DebugLog.log(TAG, "Auto-lurk: stream counted as watched")
                }
                if (s.purpose == LurkPurpose.Streak && played >= LurkPlan.STREAK_LURK_MS && !lane.raidAhead) { end = End.Watched; break }
            }
            // The time ran out while the raid waited for the streak.
            if (end == End.TimeUp && lane.raided != null && followRaid(lane)) end = End.Raided
            DebugLog.log(TAG, "Auto-lurk ended: ${end.name.lowercase()} after ${played / 60_000} min played")
            // A stream that is over isn't tried again either: Twitch can list it as live for a few minutes more.
            if (end == End.Failed || (end == End.Raided && !counted)) {
                pause(s.streamId, streakToKeep(s, counted))
            } else if (end == End.StreamOver || end == End.Raided ||
                (end == End.TimeUp && s.purpose == LurkPurpose.Streak && !counted && !retry.wasOffline)
            ) {
                pause(s.streamId)
            }
        } finally {
            withContext(NonCancellable) {
                unpicked.cancel()
                raids?.cancel()
                watch.close()
                awake.release()
                lane.exo.release()
                lanes.remove(s.channelId)
                // The lane is free before the lurk reads as ended: whoever waits for that can start at once.
                player.release(BackgroundPlayer.lurkKey(s.channelId))
                publish()
                if (lanes.isEmpty()) {
                    context.stopService(Intent(context, LurkService::class.java))
                    NotificationManagerCompat.from(context).cancel(NOTIFICATION_ID)
                } else {
                    notifyUpdate()
                }
                streaks.addLurked(s.channelId, s.streamId, System.currentTimeMillis() - s.startedAt)
            }
            // Done by itself: straight on to the next stream (a streak to keep, the next turn, or a save).
            if (end != End.Stopped || lane.restart) StreakWorker.runSoon(context)
        }
    }

    private fun publish() {
        _sessions.update { lanes.values.map { it.session } }
    }

    private fun notifyUpdate() {
        @Suppress("MissingPermission") // not allowed: Android leaves it out, and lists the lurk among the active apps
        NotificationManagerCompat.from(context).notify(NOTIFICATION_ID, notification())
    }

    /** The one notification for every lurk playing (LurkService shows it). */
    internal fun notification(): Notification {
        ensureNotificationChannel(context, CHANNEL_ID, R.string.autolurk_channel_name, NotificationManager.IMPORTANCE_LOW)
        val now = _sessions.value
        val first = now.firstOrNull()
        val stop = PendingIntent.getBroadcast(
            context, 0,
            Intent(context, LurkStopReceiver::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val title = when (now.size) {
            0, 1 -> context.getString(R.string.autolurk_notify_title, first?.name.orEmpty())
            else -> context.getString(R.string.autolurk_notify_title_two, now[0].name, now[1].name)
        }
        val builder = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .addAction(0, context.getString(R.string.autolurk_notify_stop), stop)
        if (first != null) {
            // One the user started has no set end.
            val auto = now.filter { it.purpose != LurkPurpose.User }
            val until = auto.maxOfOrNull { it.endsAt }?.let { DateFormat.getTimeFormat(context).format(Date(it)) }.orEmpty()
            val text = when {
                auto.isEmpty() -> R.string.autolurk_notify_text_user
                auto.size < now.size -> R.string.autolurk_notify_text_mixed
                now.any { it.purpose == LurkPurpose.Streak } -> R.string.autolurk_notify_text
                now.all { it.purpose == LurkPurpose.Drops } -> R.string.autolurk_notify_text_drops
                else -> R.string.autolurk_notify_text_turns
            }
            val watch = StreakWorker.open(context, first.login, lurk = false)
            builder.setContentText(context.getString(text, until))
                .setContentIntent(watch)
                .addAction(0, context.getString(R.string.autolurk_notify_watch), watch)
        }
        return builder.build()
    }

    /** Main thread: Android refused the foreground start ([LurkService]): every lurk ends. */
    internal fun foregroundRefused() {
        DebugLog.warn(TAG, "Auto-lurk: Android refused the background playback")
        lanes.values.forEach { it.stop = true; pause(it.session.streamId) }
    }

    /** Main thread: whether anything is lurked (LurkService stops itself otherwise). */
    internal fun anyPlaying(): Boolean = lanes.isNotEmpty()

    internal companion object {
        const val TAG = "streaks"
        const val CHANNEL_ID = "background_lurk"
        const val NOTIFICATION_ID = LURK_NOTIFICATION_ID
        /** How long a lurk being replaced gets to end. */
        const val SWITCH_WAIT_MS = 10_000L
        const val TICK_MS = 1_000L
        /** How long a lurk waits for a fresh stream link after an error before it counts as not to be had. */
        const val FRESH_STREAM_WAIT_MS = 20_000L
        /** A stream whose picture stands this long after its raid went is over. */
        const val RAIDER_STILL_MS = 20_000L
        /** A little after the pause, so the check finds it over. */
        const val RETRY_MARGIN_MS = 1_000L
        /** A lurk for a streak that the user stopped may start again after this. */
        const val STOPPED_REST_MS = 60 * 60_000L
        /** The longest the phone is kept awake for the tries after an error (they take about two minutes while online). */
        const val RETRY_AWAKE_MS = 5 * 60_000L
        /** A drops lurk plays this long before the check looks again (and usually goes on with it). */
        const val FARM_LURK_MS = 60 * 60_000L
        /** A lurk the user started ends with the stream; this only bounds one that never does (a 24-hour channel). */
        const val USER_LURK_MAX_MS = 12 * 60 * 60_000L
    }
}

/** How [BackgroundLurk.startByUser] went. */
enum class UserLurk {
    Started,
    /** The user started this one before. */
    Already,
    /** The stream is open in the app. */
    Watching,
    /** Every lane is taken by what the user picked. */
    Full,
    Failed,
}

/** Keeps the app in the foreground (media playback) while any background lurk plays, with their notification. */
@AndroidEntryPoint
class LurkService : Service() {
    @Inject lateinit var lurk: BackgroundLurk

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // Foreground first: Android wants it within seconds of the start, also when the service ends right away.
        val type = if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK else 0
        val started = runCatching { ServiceCompat.startForeground(this, BackgroundLurk.NOTIFICATION_ID, lurk.notification(), type) }
        if (started.isFailure) {
            lurk.foregroundRefused()
            stopSelf()
        } else if (!lurk.anyPlaying()) {
            stopSelf() // ended before the service came up
        }
        return START_NOT_STICKY
    }
}

/** The lurk notification's Stop button (also after the process was restarted: it then just clears the notification). */
@AndroidEntryPoint
class LurkStopReceiver : BroadcastReceiver() {
    @Inject lateinit var lurk: BackgroundLurk

    override fun onReceive(context: Context, intent: Intent) {
        lurk.stopAll()
        NotificationManagerCompat.from(context).cancel(LURK_NOTIFICATION_ID)
    }
}

/** The alarm at the end of a failed stream's pause, while its streak is still to keep ([BackgroundLurk.pause]). */
@AndroidEntryPoint
class LurkRetryReceiver : BroadcastReceiver() {
    @Inject lateinit var lurk: BackgroundLurk

    override fun onReceive(context: Context, intent: Intent) {
        lurk.retryNow(intent.getStringExtra(STREAM_ID) ?: return, intent.getIntExtra(TRIES, 0))
    }

    internal companion object {
        const val STREAM_ID = "stream_id"
        const val TRIES = "tries"
    }
}

private const val LURK_NOTIFICATION_ID = 7177
