package app.ultraviolet.playback

import android.content.Context
import app.ultraviolet.background.safeScope
import app.ultraviolet.debug.DebugLog
import android.app.ActivityManager
import android.os.Bundle
import android.os.Process
import android.app.PendingIntent
import android.content.Intent
import androidx.annotation.OptIn
import androidx.core.content.getSystemService
import androidx.core.net.toUri
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.LoadEventInfo
import androidx.media3.exoplayer.source.MediaLoadData
import androidx.media3.exoplayer.upstream.DefaultBandwidthMeter
import androidx.media3.common.MediaMetadata
import androidx.media3.session.CommandButton
import androidx.media3.session.MediaSession
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionResult
import app.ultraviolet.R
import app.ultraviolet.channels.ChannelChoices
import app.ultraviolet.language.AppLanguage
import app.ultraviolet.settings.NotificationArtwork
import androidx.media3.session.MediaSessionService
import app.ultraviolet.MainActivity
import app.ultraviolet.session.WebLoginStore
import app.ultraviolet.settings.LatencyPrefs
import app.ultraviolet.settings.LatencySettings
import app.ultraviolet.settings.PlaybackPrefs
import app.ultraviolet.settings.PlaybackSettings
import app.ultraviolet.settings.PlayerUiSettings
import app.ultraviolet.settings.SettingsStore
import app.ultraviolet.twitch.playback.ProgramTimeDrift
import app.ultraviolet.twitch.playback.PlaylistTail
import app.ultraviolet.twitch.playback.BufferPolicy
import app.ultraviolet.twitch.playback.CatchUp
import app.ultraviolet.twitch.playback.CatchUpState
import app.ultraviolet.twitch.playback.LowLatencyPlaylist
import app.ultraviolet.twitch.playback.PlaybackResolver
import app.ultraviolet.twitch.playback.QualityLimits
import app.ultraviolet.twitch.playback.QualityPreference
import app.ultraviolet.twitch.playback.ServerClock
import app.ultraviolet.twitch.playback.StallAction
import app.ultraviolet.twitch.playback.StallWatchdog
import app.ultraviolet.twitch.playback.StreamTiming
import app.ultraviolet.twitch.playback.StreamSwitcher
import app.ultraviolet.twitch.playback.VariantFilter
import app.ultraviolet.twitch.playback.VariantRestriction
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import javax.inject.Inject

/**
 * Owns the app's player. Running it in a media service keeps the stream (or just its audio) going when the app is
 * in the background or the screen is off, with the usual media notification and lock-screen controls. Screens talk
 * to it through a MediaController (see rememberPlayer()).
 *
 * The session sees one [SwappablePlayer]; behind it plays one ExoPlayer, or for a few seconds two, while the stream
 * switches seamlessly between its main copy and an ad-free backup copy ([switcher], see StreamSwitcher). All the
 * service's own handling (errors, stalls, statistics, the startup skip) follows the ExoPlayer that plays: events
 * of one still loading in the background are ignored.
 */
@OptIn(UnstableApi::class)
@AndroidEntryPoint
class PlaybackService : MediaSessionService() {
    @Inject lateinit var adBlocker: AdBlocker
    @Inject lateinit var http: OkHttpClient
    @Inject lateinit var nowPlaying: NowPlaying
    @Inject lateinit var awayRaids: AwayRaids
    @Inject lateinit var playbackSettings: PlaybackSettings
    @Inject lateinit var clock: ServerClock
    @Inject lateinit var network: NetworkMonitor
    @Inject lateinit var uiSettings: PlayerUiSettings
    @Inject lateinit var resolver: PlaybackResolver
    @Inject lateinit var settings: SettingsStore
    @Inject lateinit var webLogin: WebLoginStore
    @Inject lateinit var latencySettings: LatencySettings
    @Inject lateinit var dataSaver: app.ultraviolet.settings.DataSaver
    @Inject lateinit var channelPlayback: app.ultraviolet.channels.ChannelPlayback
    @Inject lateinit var chatDelays: app.ultraviolet.chat.ChatDelays

    private var session: MediaSession? = null
    private val scope = safeScope(Dispatchers.Main)
    private lateinit var speedControl: LiveSpeedControl
    /** So the chat can wait while the video is further behind than usual. */
    private val lateness by lazy { VideoLateness(chatDelays, adBlocker, speedControl) }
    /** Reconnects, fresh tokens, getting back to live after breaks (see the class). */
    private lateinit var resilience: PlaybackResilience
    /** What the media session sees; [engine]'s player behind it. */
    private lateinit var host: SwappablePlayer
    /** The ExoPlayer that plays now (and its speed gate). */
    private lateinit var engine: PlayerEngine
    private val player: ExoPlayer get() = engine.player
    /** Main stream ⇄ backup copy, seamlessly where possible (see SeamlessSwitchOps). */
    private lateinit var switcher: StreamSwitcher<PlayerEngine>
    private lateinit var dataSources: DataSource.Factory
    /** The next item change is a switch between the main stream and its backup copy, not a new stream. */
    private var adSwitch = false
    /** Starts from Media3's guess for this kind of network, then learns from the segments (LiveBandwidthMeter). */
    private val bandwidth by lazy { LiveBandwidthMeter(DefaultBandwidthMeter.getSingletonInstance(this).bitrateEstimate) }
    /** Whether the channel has Twitch's low latency on (its playlists list prefetch segments); null until known. */
    @Volatile private var streamHasPrefetch: Boolean? = null
    private var prefs = PlaybackPrefs()
    private var callPause: CallPause? = null
    /** Read on the loader thread for every playlist. */
    @Volatile private var restriction = VariantRestriction.None
    @Volatile private var prefetch = true
    /** When playback was paused (elapsedRealtime), while it is. */
    private var pausedAt: Long? = null
    private var droppedFrames = 0
    /** Where stuttering comes from (connection, Twitch, broadcaster, this phone): see FrameDrops. */
    private val frameDrops = FrameDrops()
    private var stallsSeen = 0
    private var bytesLoaded = 0L
    /** Lurking took the sound away, so its end brings it back; not once Unmute did, nor if it was muted already. */
    private var lurkOwesSound = false
    /** Whether lurk's muting has been applied for the stream's current choice (lurking with sound doesn't mute). */
    private var lurkApplied = false
    /** The next STATE_READY is the start of a stream (or a reload): line playback up with the target once. */
    private var skipOnReady = true
    /** The seek being reported is that skip itself (it mustn't arm another one). */
    private var skipping = false
    /** The channel of the item that plays: a reload of the same one keeps what the latency governor learned. */
    private var lastMediaId: String? = null
    /** What the switch under way is for, for the debug log ("Ad copy switch", "Reload"). */
    private var switchPurpose = PURPOSE_COPY

    override fun attachBaseContext(newBase: Context) = super.attachBaseContext(AppLanguage.wrap(newBase))

    override fun onCreate() {
        super.onCreate()
        // Playlists go through the ad filter, then get the quality restriction (master playlists) or Twitch's
        // low-latency prefetch segments (media playlists); everything is fetched with the app's HTTP client.
        dataSources = PlaylistFilteringDataSource.Factory(
            DefaultDataSource.Factory(this, OkHttpDataSource.Factory(http)),
        ) { url, text -> rewritePlaylist(url, text) }
        // Far behind: back to the latency target (not Media3's default position, see seekToTarget).
        speedControl = LiveSpeedControl(clock, drift = programTimes, log = { DebugLog.log("playback", it) }) { scope.launch { seekToTarget() } }
        speedControl.configure(prefs.latencyMode, prefs.catchUpSpeed)
        callPause = CallPause(this, enabled = { !prefs.pauseForOtherAudio }, isPlaying = { player.playWhenReady }) { player.playWhenReady = it }
        engine = buildEngine(active = true)
        host = SwappablePlayer(engine.player)
        resilience = PlaybackResilience(
            currentPlayer = { player },
            scope = scope,
            network = network,
            status = nowPlaying.asConnectionSink(),
            adBlocker = adBlocker,
            speedControl = speedControl,
            mode = { prefs.latencyMode to prefs.catchUpSpeed },
            freshUrl = ::freshUrl,
            withLiveConfiguration = ::withLiveConfiguration,
            beforeReload = { switcher.cancel() },
            jumpToTarget = ::seekToTarget,
            seamlessReload = ::reloadSeamlessly,
        )
        val lowRam = getSystemService<ActivityManager>()?.isLowRamDevice == true
        // Without a second player, splicing a backup in another quality beats a reload (see AdBlocker).
        adBlocker.seamlessSwitching = !lowRam
        switcher = StreamSwitcher(
            scope = scope,
            ops = SeamlessSwitchOps(
                host = host,
                current = { engine },
                build = { buildEngine(active = false) },
                itemFor = { url, playing -> withLiveConfiguration(playing.withUrl(url)) },
                currentSpeed = { speedControl.last?.speed ?: 1f },
                // Live minus the target, in Twitch's clock: a switch never lands closer to live than that.
                maxProgramMs = { System.currentTimeMillis() - (clock.deviceAheadMs ?: 0) - speedControl.targetMs() },
                audioAttributes = AUDIO_ATTRIBUTES,
                audioFocus = { prefs.pauseForOtherAudio },
                lowRam = lowRam,
                handedOver = ::onHandedOver,
                inPlaceSwitch = ::switchInPlace,
            ),
            clock = android.os.SystemClock::elapsedRealtime,
        )
        scope.launch { followSettings() }
        scope.launch { followLevel() }
        scope.launch { followLatencySettings() }
        // Wi-Fi ⇄ mobile data: the latency governor starts from / moves to what that network held before.
        scope.launch {
            network.onlineStates().collect {
                speedControl.onNetwork(it.metered)
                bandwidth.onNetwork(it.metered, DefaultBandwidthMeter.getSingletonInstance(this@PlaybackService).bitrateEstimate) { m -> DebugLog.log("playback", m) }
            }
        }
        scope.launch {
            // An ad break without the segments still being made (a higher floor while it lasts); one waited out on
            // purpose (Paused) stalls by design, which says nothing about the connection.
            adBlocker.adBreak.collect { brk ->
                speedControl.ignoreStalls = brk?.mode == AdBreakMode.Paused || brk?.recording == true
                speedControl.hold = brk?.recording == true
                speedControl.onAdBreak(brk != null && !brk.atLiveEdge && !brk.recording)
            }
        }
        scope.launch { followChoices() }
        scope.launch { followDataSaver() }
        scope.launch { followNotificationPicture() }
        scope.launch { awayRaids.follow { host } }
        // The buttons' names, in the new language.
        scope.launch { AppLanguage.changes.drop(1).collect { buttonsShown = null; showMediaButtons() } }
        scope.launch {
            nowPlaying.commands.collect { command ->
                when (command) {
                    PlayerCommand.Restart -> {
                        // A refresh also fetches a fresh URL (a new token, the ad-free check again). While the stream
                        // plays, a second player loads it and takes over in step (no rebuffer); else a reload.
                        if (nowPlaying.connection.value is ConnectionStatus.Failed) resilience.retryNow() else resilience.reload(fresh = true, play = true)
                    }
                    PlayerCommand.JumpToLive -> {
                        seekToTarget()
                        player.play()
                    }
                    PlayerCommand.Pause -> player.pause()
                    PlayerCommand.Stop -> {
                        switcher.cancel()
                        player.stop()
                        player.clearMediaItems()
                        adBlocker.reset()
                        nowPlaying.cleared()
                    }
                }
            }
        }
        // The sleep timer went off: paused (a paused stream resumes at live when played again).
        scope.launch { SleepTimer.expired.collect { player.pause() } }
        scope.launch { publishStats() }
        scope.launch {
            // Switch between the main stream and the ad-free backup copy (same stream, other playlist): a second
            // player loads it in the background and takes over in step; the old reload in place if it can't.
            adBlocker.switches.collect { url ->
                if (player.stoppedOnPurpose) {
                    // Loading the other copy would start the stopped stream playing: only noted, for when it starts.
                    player.currentMediaItem?.let { player.setMediaItem(withLiveConfiguration(it.withUrl(url))) }
                    return@collect
                }
                switcher.switchTo(url)
            }
        }
        scope.launch { watchForStalls() }
        scope.launch {
            adBlocker.restarts.collect { immediate ->
                if (immediate) {
                    if (!player.stoppedOnPurpose) resilience.reload(fresh = false, seamless = false)
                } else {
                    // A blocked break ended; normally playback just continues. Restart only if it got stuck.
                    delay(4_000)
                    if (player.mediaItemCount > 0 && player.playWhenReady && !player.isPlaying && !player.stoppedOnPurpose) resilience.restart(fresh = false)
                }
            }
        }
        resilience.start()
        val open = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        session = MediaSession.Builder(this, host)
            .setSessionActivity(open)
            // Lurk, Close and Mute in the media notification (and the lock screen / quick settings media controls).
            .setMediaButtonPreferences(mediaButtons(lurking = nowPlaying.choices.value.lurking, muted = player.volume == 0f))
            .setCallback(object : MediaSession.Callback {
                // Any installed app can ask to connect (the service has to be open to the system). Android's own media
                // controllers only reach the system, apps with notification access and the like; the others are
                // held to the same here. Those allowed in play, pause, seek and mute; what plays, and on which
                // surface, is up to the app's own screens.
                override fun onConnect(session: MediaSession, controller: MediaSession.ControllerInfo): MediaSession.ConnectionResult {
                    val platform = controller.controllerVersion == MediaSession.ControllerInfo.LEGACY_CONTROLLER_VERSION
                    if (!platform && !controller.isTrusted) return MediaSession.ConnectionResult.reject()
                    val own = controller.uid == Process.myUid()
                    return MediaSession.ConnectionResult.AcceptedResultBuilder(session)
                        .setAvailableSessionCommands(
                            MediaSession.ConnectionResult.DEFAULT_SESSION_COMMANDS.buildUpon().add(LURK_COMMAND).add(CLOSE_COMMAND).add(MUTE_COMMAND).build(),
                        )
                        .setAvailablePlayerCommands(if (own) MediaSession.ConnectionResult.DEFAULT_PLAYER_COMMANDS else OTHER_APPS_COMMANDS)
                        .build()
                }

                override fun onCustomCommand(
                    session: MediaSession,
                    controller: MediaSession.ControllerInfo,
                    customCommand: SessionCommand,
                    args: Bundle,
                ): ListenableFuture<SessionResult> {
                    when (customCommand.customAction) {
                        ACTION_LURK -> nowPlaying.setLurking(!nowPlaying.choices.value.lurking)
                        ACTION_MUTE -> toggleMute()
                        // The same as the mini player's close: the stream stops and the notification goes away.
                        ACTION_CLOSE -> nowPlaying.send(PlayerCommand.Stop)
                        else -> return super.onCustomCommand(session, controller, customCommand, args)
                    }
                    return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
                }

                // Items arrive from our own screens; rebuild the playable URI if it didn't survive the hand-over.
                // The live target comes from the playback settings (see withLiveConfiguration). The request metadata
                // goes: Media3 shows it to every media controller, and the address in it carries the stream's token.
                override fun onAddMediaItems(
                    mediaSession: MediaSession,
                    controller: MediaSession.ControllerInfo,
                    mediaItems: MutableList<MediaItem>,
                ): ListenableFuture<MutableList<MediaItem>> = Futures.immediateFuture(
                    mediaItems.map { item ->
                        // Another channel starts at its own safe target, not at what the last one learned.
                        if (item.mediaId.isNotBlank() && item.mediaId != lastMediaId) speedControl.reset(newSession = true, channel = item.mediaId)
                        val playable = if (item.localConfiguration != null) item
                        else item.buildUpon().setUri(item.requestMetadata.mediaUri).setMimeType(MimeTypes.APPLICATION_M3U8).build()
                        withLiveConfiguration(playable.buildUpon().setRequestMetadata(MediaItem.RequestMetadata.EMPTY).build())
                    }.toMutableList(),
                )
            })
            .build()
        // The Mute button follows the volume, whoever changed it (player screen, lurk, a switch between copies).
        host.addListener(object : Player.Listener {
            override fun onVolumeChanged(volume: Float) = showMediaButtons()
        })
    }

    /**
     * An ExoPlayer for the service: the first one ([active]), or the second one of a seamless switch, which stays
     * silent (no audio focus) and doesn't steer the catch-up until it takes over. Both share the data sources (the
     * ad filter), the bandwidth estimate and the speed control's state, each has its own buffers (BufferPolicy.MAIN:
     * for live, only as deep as the distance to the live edge, and capped in bytes).
     */
    private fun buildEngine(active: Boolean): PlayerEngine {
        val gate = PlayerSpeedGate(speedControl, active)
        // Downloads that fail for lack of a network are retried until it's back, instead of killing playback.
        val errorPolicy = ResilientLoadErrorPolicy(onNetworkError = { attempt -> if (gate.active) resilience.onNetworkRetry(attempt) })
        val buffers = BufferPolicy.MAIN
        // See BufferPolicy: steady loading, start fast, nothing kept behind the playhead, bounded memory; when to
        // start and go on after a stall follows the latency governor's target.
        val loadControl = GovernedLoadControl(buffers) { afterRebuffer -> speedControl.startThresholdMs(buffers, afterRebuffer) }
        val exo = ExoPlayer.Builder(this)
            // Sound kept on the picture's clock across splices (ad slots, ad pods): see SyncedAudioSink.
            .setRenderersFactory(SyncedRenderersFactory(this, level = nowPlaying.level))
            .setMediaSourceFactory(DefaultMediaSourceFactory(dataSources).setLoadErrorHandlingPolicy(errorPolicy))
            .setLivePlaybackSpeedControl(gate)
            .setBandwidthMeter(bandwidth)
            .setTrackSelector(SteadyTrackSelector(this))
            .setAudioAttributes(AUDIO_ATTRIBUTES, /* handleAudioFocus = */ active && prefs.pauseForOtherAudio)
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .setLoadControl(loadControl)
            .build()
        exo.addListener(EngineListener(exo))
        exo.addAnalyticsListener(object : AnalyticsListener {
            override fun onDroppedVideoFrames(eventTime: AnalyticsListener.EventTime, droppedFrames: Int, elapsedMs: Long) {
                if (exo === player && pictureSettled) this@PlaybackService.droppedFrames += droppedFrames
            }

            override fun onLoadCompleted(eventTime: AnalyticsListener.EventTime, loadEventInfo: LoadEventInfo, mediaLoadData: MediaLoadData) {
                // Both players' downloads count: they share the connection.
                bytesLoaded += loadEventInfo.bytesLoaded
                val mediaMs = mediaLoadData.mediaMs()
                if (mediaMs != null) bandwidth.onSegmentLoaded(loadEventInfo.bytesLoaded, loadEventInfo.loadDurationMs, mediaMs)
                if (exo !== player) return
                resilience.onLoadCompleted()
                // How late the live edge's segments arrive (not during a break: those come from elsewhere).
                if (adBlocker.adBreak.value != null) return
                val lag = arrivalLagMs(eventTime, loadEventInfo, mediaLoadData, clock.deviceAheadMs ?: 0, programTimes)
                lag?.let(speedControl::onArrival)
                if (mediaMs == null || mediaMs <= 0) return
                frameDrops.onSegment(loadEventInfo.loadDurationMs, mediaMs, lag)
                // Streamed as it was made (prefetch only: elsewhere a slow load is a slow connection).
                if (prefetch && streamHasPrefetch == true && loadEventInfo.loadDurationMs * 2 >= mediaMs) speedControl.onEdgeLoad()
            }
        })
        return PlayerEngine(exo, gate)
    }

    /** The service's handling of [exo]'s events, while it is the player that plays. */
    private inner class EngineListener(private val exo: ExoPlayer) : Player.Listener {
        private val current: Boolean get() = exo === player

        override fun onEvents(player: Player, events: Player.Events) {
            if (current && events.containsAny(Player.EVENT_PLAY_WHEN_READY_CHANGED, Player.EVENT_PLAYBACK_STATE_CHANGED, Player.EVENT_MEDIA_ITEM_TRANSITION)) {
                playerChanges.value++
            }
        }

        override fun onPlayerError(error: PlaybackException) {
            // Behind the live window after a long pause, a lost network, an expired token, a blocked ad
            // break that left no segments: PlaybackResilience gets it playing again or says why it can't.
            if (current) resilience.onPlayerError(error)
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            if (!current) return
            // Stopped from outside (the screen closed, another channel opened, leaving the app set to stop): a
            // second player still loading a copy of this stream must not take over and start it again.
            if (playbackState == Player.STATE_IDLE && exo.playerError == null) switcher.cancel()
            // Something (a retry, a screen) started the stream while the data saver says no: stopped again.
            if (dataSaverStops && playbackState != Player.STATE_IDLE) {
                scope.launch { enforceDataSaver() }
                return
            }
            resilience.onPlaybackStateChanged(playbackState)
            if (playbackState == Player.STATE_READY && skipOnReady) {
                skipOnReady = false
                skipToTarget()
            }
        }

        // Any seek (jump to live, play after pause, a restart, the stall fix) lands on a segment start again.
        override fun onPositionDiscontinuity(oldPosition: Player.PositionInfo, newPosition: Player.PositionInfo, reason: Int) {
            if (!current || reason != Player.DISCONTINUITY_REASON_SEEK) return
            lateness.onSeek(oldPosition, newPosition)
            speedControl.onSeek()
            if (skipping) skipping = false else skipOnReady = true
        }

        // A live stream resumed after a pause (the PiP window's play button, the notification, headphones, …)
        // goes back to live rather than playing on from where it stopped, which may have left the window.
        override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
            if (!current) return
            callPause?.onPlayPause()
            if (!playWhenReady) {
                pausedAt = android.os.SystemClock.elapsedRealtime()
                return
            }
            val since = pausedAt?.let { android.os.SystemClock.elapsedRealtime() - it }
            pausedAt = null
            if (since != null && since > RESUME_AT_LIVE_AFTER_MS && exo.isCurrentMediaItemLive) {
                exo.seekToLatency(speedControl.targetPhoneMs())
            }
        }

        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            if (!current || reason == Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT) return
            lateness.onJump()
            if (adSwitch) {
                // Same stream, other copy: keep the catch-up state and statistics, just line up with the target.
                adSwitch = false
                skipOnReady = true
                speedControl.forgetOffset() // the other copy's timeline: measured afresh at the live edge
            } else {
                // Another stream (or none) from outside: a second player loading a copy of the old one is thrown
                // away. The service's own reloads have ended theirs already.
                switcher.cancel()
                // A reload of the same channel keeps what the latency governor learned about the connection.
                val id = mediaItem?.mediaId?.takeIf { it.isNotBlank() }
                resetStats(newSession = id == null || id != lastMediaId, channel = id)
                if (id != lastMediaId) player.clearQualityPick() // it was one of the other channel's qualities
                lastMediaId = id
            }
            followProxy(mediaItem)
        }
    }

    /**
     * A seamless switch is done: [next] plays now, in step with the old one (or [jumpMs] apart). If the old one
     * wasn't playing ([inStep] false: a pre-roll, a stall), the new one starts like a fresh stream: the startup
     * skip lines it up with the target. Its state may differ from the old one's, so the resilience hears it.
     */
    private fun onHandedOver(next: PlayerEngine, jumpMs: Long, inStep: Boolean) {
        engine = next
        playerChanges.value++
        lateness.onJump()
        skipping = false
        skipOnReady = false
        speedControl.forgetOffset() // the new player's timeline: measured afresh, as after a switch in place
        resilience.onPlaybackStateChanged(next.player.playbackState)
        if (!inStep) {
            if (next.player.playbackState == Player.STATE_READY) skipToTarget() else skipOnReady = true
        }
        followProxy(next.player.currentMediaItem)
        val what = switchPurpose
        switchPurpose = PURPOSE_COPY
        DebugLog.log(
            "playback",
            when {
                !inStep -> "$what: switched while waiting"
                jumpMs == 0L -> "$what: switched seamlessly"
                else -> "$what: switched with a $jumpMs ms jump"
            },
        )
    }

    /**
     * A reload (a fresh stream link, audio only / lurk on or off) done like a switch between copies: a second
     * player loads [item] in the background and takes over in step, so the picture doesn't freeze and nothing
     * rebuffers. [fallback]: the plain reload, when that can't be done (low-RAM phone, the player in an error) or
     * doesn't work out (the new player fails or isn't ready within the switch's timeout).
     */
    private fun reloadSeamlessly(item: MediaItem, fallback: () -> Unit) {
        val url = item.streamUrl
        if (url == null) {
            fallback()
            return
        }
        switchPurpose = PURPOSE_RELOAD
        val started = switcher.switchTo(url, force = true) {
            switchPurpose = PURPOSE_COPY
            DebugLog.log("playback", "Reloading the stream (no seamless reload possible)")
            fallback()
        }
        if (started) DebugLog.log("playback", "Reloading the stream seamlessly")
    }

    /** Jumps to the latency target (see seekToLatency): never closer to live than the governor allows. */
    private fun seekToTarget() {
        player.seekToLatency(speedControl.targetPhoneMs())
    }

    /** A stream through a proxy gets a little more room (its playlists take an extra hop). */
    private fun followProxy(item: MediaItem?) {
        val url = item?.streamUrl ?: return
        speedControl.onProxied(StreamTiming.isProxied(url))
    }

    /** The old switch: the playing player loads the other copy (the picture holds its last frame meanwhile). */
    private fun switchInPlace(url: String) {
        val item = player.currentMediaItem ?: return
        // The playlists of both copies have been polled through the same HTTP client, so the connections are warm.
        adSwitch = true
        adBlocker.keepSession(url)
        player.setMediaItem(withLiveConfiguration(item.withUrl(url)))
        player.prepare()
        player.play()
    }

    /**
     * Unsticks playback that froze although it should play (TwitchAdSolutions' PlayerBufferingFix): mixing streams
     * around ad breaks can leave the player waiting forever. StallWatchdog picks the smallest fix (a seek where it
     * stands when media is buffered, the latency target when nothing arrives, a reload when that didn't hold) and
     * leaves a slow but loading connection to the latency governor. Not while an ad break is deliberately paused.
     */
    private suspend fun watchForStalls() {
        val watchdog = StallWatchdog()
        while (true) {
            delay(StallWatchdog.CHECK_MS)
            val player = player
            val shouldPlay = playWanted && adBlocker.adBreak.value.let { it == null || (it.mode != AdBreakMode.Paused && !it.recording) }
            val position = player.currentPosition
            val buffered = player.bufferedPosition
            val action = watchdog.check(shouldPlay, player.isPlaying, position, buffered, android.os.SystemClock.elapsedRealtime())
            if (action == StallAction.None) {
                awaitPlay()
                continue
            }
            DebugLog.warn("playback", "Playback stuck (${(buffered - position).coerceAtLeast(0)} ms buffered): $action")
            when (action) {
                StallAction.Nudge -> player.seekTo(position)
                StallAction.JumpToLive -> seekToTarget()
                StallAction.Restart -> resilience.restart(fresh = false)
                StallAction.None -> Unit
            }
            watchdog.reset()
        }
    }

    /** What Media3's program times are off by (see ProgramTimeDrift): fed with the main stream's playlists. */
    private val programTimes = ProgramTimeDrift()

    /** Segments already handed out stay listed when a rewrite would end the playlist before them: see PlaylistTail. */
    private val playlistTail = PlaylistTail { held ->
        val count = held.last - held.first + 1
        val during = if (adBlocker.adBreak.value != null) "during an ad break" else "outside an ad break"
        DebugLog.log(
            "playback",
            "Playlist ended at segment ${held.first - 1}, the player already had up to ${held.last} ($during, " +
                "low latency ${if (prefetch) "on" else "off"}): $count segment(s) kept listed",
        )
    }

    private fun rewritePlaylist(url: String, text: String): String {
        val filtered = adBlocker.process(url, text, lowLatency = prefetch)
        val main = !adBlocker.isBackupCopy(url)
        return if ("#EXT-X-STREAM-INF" in filtered) {
            // A new timeline for Media3 (start, reload, switch): its program times start over.
            if (main) programTimes.reset()
            LowLatencyPlaylist.markIndependentSegments(VariantFilter.restrict(filtered, restriction, url))
        } else {
            // How close to live this stream can be played (segment length, Twitch's prefetch, LL-HLS tags): the
            // latency governor's floor. During an ad break the break's own playlists don't count.
            val duringBreak = adBlocker.adBreak.value != null
            speedControl.observeMediaPlaylist(text, duringBreak)
            if (!duringBreak) streamHasPrefetch = LowLatencyPlaylist.hasPrefetch(text)
            // Twitch's declared target duration (6 s) would make the player reload every 6 s: see the function.
            // Segments put back first, so the target duration covers them.
            val out = LowLatencyPlaylist.tightenTargetDuration(
                playlistTail.hold("${adBlocker.numbering} $url", if (prefetch) LowLatencyPlaylist.addPrefetchSegments(filtered) else filtered),
            )
            if (main) {
                val before = programTimes.latestMs
                val behindBefore = programTimes.behindMs
                // Not during a break: its playlists are timed by the ad server.
                programTimes.onPlaylist(out, if (duringBreak) null else System.currentTimeMillis() - (clock.deviceAheadMs ?: 0L))
                val behind = programTimes.behindMs
                if (kotlin.math.abs(behind - behindBefore) >= BEHIND_LOG_MS || (behind == 0L) != (behindBefore == 0L)) {
                    DebugLog.log(
                        "playback",
                        if (behind == 0L) "Twitch's timestamps keep real time again" else
                            "Twitch's timestamps run %.1f s behind real time (e.g. the streamer dropping packets): not counted in the latency".format(java.util.Locale.ROOT, behind / 1000.0),
                    )
                }
                val jump = programTimes.latestMs - before
                if (kotlin.math.abs(jump) >= DRIFT_LOG_MS) {
                    DebugLog.log("playback", "Program times jumped %+.1f s (a gap in the stream, e.g. the streamer reconnecting; %+.1f s in all, not counted in the latency)".format(java.util.Locale.ROOT, jump / 1000.0, programTimes.latestMs / 1000.0))
                }
            }
            out
        }
    }

    /** A new master playlist URL for [login], by the same rules as when the stream started (StreamSource). */
    private suspend fun freshUrl(login: String): String {
        webLogin.awaitLoaded()
        val resolved = StreamSource.resolve(login, resolver, settings.proxy.first(), webLogin.login.value, webLogin.benefits)
        // Another channel was opened while this was fetched: its own decision stands.
        if (player.currentMediaItem?.mediaId == login) adBlocker.setAdFree(login, resolved.adFree)
        return resolved.playback.masterPlaylistUrl
    }

    /**
     * Where in the live window a stream starts: the latency governor's current target behind live (phone clock),
     * with its floor and cap as the offsets' bounds and the catch-up range as the speeds' (Media3's own speed
     * control is replaced, so those are for Media3's start position and the record).
     */
    private fun withLiveConfiguration(item: MediaItem): MediaItem {
        val ahead = clock.deviceAheadMs ?: 0
        return item.buildUpon()
            .setLiveConfiguration(
                MediaItem.LiveConfiguration.Builder()
                    .setTargetOffsetMs(speedControl.targetMs() + ahead)
                    .setMinOffsetMs(speedControl.floorMs() + ahead)
                    .setMaxOffsetMs(speedControl.maxTargetMs() + ahead)
                    .setMinPlaybackSpeed(CatchUp.MIN_EASE_SPEED)
                    .setMaxPlaybackSpeed(prefs.catchUpSpeed)
                    .build(),
            )
            .build()
    }

    private suspend fun followSettings() {
        playbackSettings.prefs.collect { new ->
            val old = prefs
            prefs = new
            speedControl.configure(new.latencyMode, new.catchUpSpeed)
            // Audio focus off: other apps' sound no longer pauses the stream (and the stream no longer pauses them).
            if (old.pauseForOtherAudio != new.pauseForOtherAudio) player.setAudioAttributes(AUDIO_ATTRIBUTES, new.pauseForOtherAudio)
            prefetch = new.lowLatency
            // Prefetch segments and the start position only change with a reload: do it now, not on the next stream.
            // (A plain reload: the prefetch setting applies to both players' playlists at once.)
            // A stream stopped on purpose loads its playlists anew when it is started again.
            if (old.lowLatency != new.lowLatency && player.mediaItemCount > 0 && !player.stoppedOnPurpose) resilience.reload(fresh = false, seamless = false)
        }
    }

    /**
     * The volume remembered for the channel that plays, or the one for all others. A stream that is muted (by hand, for
     * lurking) stays so: it is the level to come back to. The slider's own changes are applied already when they arrive.
     */
    private suspend fun followLevel() {
        combine(
            nowPlaying.channel.map { it?.login },
            channelPlayback.saved,
            playbackSettings.prefs.map { it.volume },
        ) { login, memory, others -> login to (memory.volume(login) ?: others) }
            .distinctUntilChanged()
            .collect { (_, level) -> nowPlaying.level.follow(player, level) }
    }

    /** Settings › Playback: adapt the latency target to the connection, and the lowest latency allowed. */
    private suspend fun followLatencySettings() {
        latencySettings.prefs.collect { p: LatencyPrefs ->
            speedControl.configureGovernor(p.adapt, p.floor)
        }
    }

    private var lastLimits: QualityLimits? = null
    /** The day's mobile data limit was last seen reached (told once per time it's reached). */
    private var capToldAbout = false

    /**
     * Lurk / audio only (the stream's choices) and the quality for the network in use (Wi-Fi or mobile data): the one
     * picked on this channel before (ChannelPlayback), else the default (PlayerUiSettings). Height caps and lurk apply
     * without a reload (SteadyTrackSelector); audio only needs one (master playlist).
     * A moment without a network doesn't count as a change of network.
     */
    private suspend fun followChoices() {
        val picked = combine(nowPlaying.channel.map { it?.login }, channelPlayback.saved) { login, memory ->
            // (A quality of its own for each kind of network, so a pick on Wi-Fi never costs mobile data.)
            memory.on to listOf(false, true).associateWith { memory.quality(login, metered = it) }
        }.distinctUntilChanged()
        var lastMetered: Boolean? = null
        combine(nowPlaying.choices, network.onlineStates(), uiSettings.prefs, dataSaver.decisions, picked) { choices, net, ui, saver, (remember, own) ->
            val default = QualityPreference.forNetwork(net.metered, ui.wifiQuality, ui.mobileQuality)
            // Audio only for a network is there to save its data: a channel's quality doesn't undo it.
            val pick = own[net.metered].takeIf { default != QualityPreference.AudioOnly }
            WantedQuality(choices, saver, pick?.let(ChannelChoices::limits) ?: default.limits, if (pick != null) "$pick, picked on this channel" else "$default", net.metered, remember)
        }.collect { (choices, saver, base, quality, metered, remember) ->
            // The quality picked by hand was for the other network: this one has its own.
            if (remember && lastMetered != null && lastMetered != metered) player.clearQualityPick()
            lastMetered = metered
            val maxBitrate = saver.maxVideoBitrate
            if (saver.capReached != capToldAbout) {
                capToldAbout = saver.capReached
                if (saver.capReached && !saver.stopStreams) {
                    DebugLog.log("playback", "Data saver: today's mobile data limit reached")
                    android.widget.Toast.makeText(applicationContext, if (saver.audioOnly) R.string.data_cap_reached_audio else R.string.data_cap_reached_lowest, android.widget.Toast.LENGTH_LONG).show()
                }
            }
            // The day's mobile data limit can ask for sound only (Settings › Data saver).
            val limits = base.copy(maxBitrate = maxBitrate).let { if (saver.audioOnly) it.copy(audioOnly = true) else it }
            val wanted = choices.restriction(soundOnly = limits.audioOnly)
            // Lurk is a limit like any other: the player goes on with its next segment, and the sound with it.
            val lurks = wanted == VariantRestriction.LowestVideo
            val changed = (wanted == VariantRestriction.AudioOnly) != (restriction == VariantRestriction.AudioOnly)
            if (limits != lastLimits) {
                DebugLog.log("playback", "Quality for this network: $quality" + (maxBitrate?.let { ", data saver cap ${it / 1000} kbit/s" } ?: ""))
                lastLimits = limits
            }
            restriction = wanted
            // On the player that plays; a second one of a switch under way gets the same when it takes over.
            player.applyQualityLimits((if (limits.audioOnly) QualityLimits() else limits).copy(lowest = lurks))
            // Only on a change of lurk: sound brought back with Unmute while lurking stays.
            val muteForLurk = choices.lurking && !choices.lurkSound
            if (muteForLurk != lurkApplied) {
                lurkApplied = muteForLurk
                if (muteForLurk) {
                    lurkOwesSound = player.volume > 0f
                    player.volume = 0f
                } else {
                    if (lurkOwesSound) nowPlaying.level.hear(player)
                    lurkOwesSound = false
                }
            }
            showMediaButtons()
            // Audio only, or no longer: the master playlist has to be loaded again for the player to see the others.
            if (changed && player.mediaItemCount > 0 && !player.stoppedOnPurpose) resilience.reload(fresh = false)
        }
    }

    /** Settings › Data saver wants streams stopped (a metered network). */
    private var dataSaverStops = false
    /** The stream was stopped by the data saver and waits for it to step aside. */
    private var stoppedForData = false

    private suspend fun followDataSaver() {
        dataSaver.decisions.collect { d ->
            dataSaverStops = d.stopStreams
            enforceDataSaver()
        }
    }

    /**
     * Stops a stream that plays (or starts) while the data saver says no; once it steps aside ("Play anyway", an
     * unmetered network) the stream starts again at live, or waits for Try again if Settings says not to.
     */
    private fun enforceDataSaver() {
        if (dataSaverStops) {
            if (player.mediaItemCount == 0 || player.playbackState == Player.STATE_IDLE && stoppedForData) return
            if (!stoppedForData) DebugLog.log("playback", "Data saver: stream stopped on a metered network")
            stoppedForData = true
            player.stop()
            nowPlaying.publishConnection(ConnectionStatus.DataSaver)
        } else if (stoppedForData) {
            stoppedForData = false
            val stillMetered = network.current().metered // "Play anyway"
            if (player.mediaItemCount == 0) {
                nowPlaying.publishConnection(ConnectionStatus.Ok)
            } else if (stillMetered || dataSaver.prefs.value.resumeUnmetered) {
                DebugLog.log("playback", "Data saver: stream starts again")
                nowPlaying.publishConnection(ConnectionStatus.Reconnecting(1))
                scope.launch { resilience.reload(fresh = true, seamless = false, play = stillMetered) }
            } else {
                nowPlaying.publishConnection(ConnectionStatus.Failed(getString(R.string.data_saver_stopped)))
            }
        }
    }

    /** Counts up whenever the player starts, stops or gets another stream (EngineListener). */
    private val playerChanges = MutableStateFlow(0)

    /** The player plays, or loads to play. */
    private val playWanted: Boolean
        get() = player.playWhenReady && player.mediaItemCount > 0 && player.playbackState != Player.STATE_IDLE && player.playbackState != Player.STATE_ENDED

    /** While nothing plays, the loops that look at the player every second rest. */
    private suspend fun awaitPlay() {
        playerChanges.first { playWanted }
    }

    /** The seconds something has shown the picture for (counted up to [PICTURE_SETTLES_LOOKS]). */
    private var pictureLooks = 0
    /** Just back on screen it catches up on the frames since the last keyframe: those aren't dropped for being late. */
    private val pictureSettled: Boolean get() = pictureLooks >= PICTURE_SETTLES_LOOKS

    private suspend fun publishStats() {
        while (scope.isActive) {
            delay(STATS_MS)
            val player = player
            // A muted lurk isn't watched: its chat needn't wait.
            val watched = nowPlaying.channel.value?.login?.takeIf { nowPlaying.choices.value.run { !lurking || lurkSound } }
            if (player.mediaItemCount == 0 || player.playbackState == Player.STATE_IDLE) {
                nowPlaying.publish(null)
                // Loading again after an error: chat goes on waiting a while, as for any picture that stands still.
                lateness.look(watched, player.takeIf { it.mediaItemCount > 0 }, streamHasPrefetch)
                if (player.playerError == null && !lateness.waiting) awaitPlay()
                continue
            }
            lateness.look(watched, player, streamHasPrefetch)
            // Not while the stream's recording fills an ad break: its segments sit at the times of the live ones.
            val timed = adBlocker.adBreak.value?.recording != true
            val offset = player.currentLiveOffset.takeIf { it != C.TIME_UNSET && timed }
            val decision = speedControl.last
            val format = player.videoFormat
            val latency = offset?.let(speedControl::latencyMs)
            val bitrate = format?.bitrate?.takeIf { it > 0 }?.toLong()
            val frameRate = format?.frameRate?.takeIf { it > 0 }
            val throughput = bandwidth.bitrateEstimate.takeIf { it > 0 }
            if (player.isPlaying) speedControl.onThroughput(bandwidth.bitrateEstimate, bitrate)
            if (speedControl.stalls > stallsSeen) frameDrops.onStall()
            stallsSeen = speedControl.stalls
            pictureLooks = if (host.pictureShown) (pictureLooks + 1).coerceAtMost(PICTURE_SETTLES_LOOKS) else 0
            if (!pictureSettled) {
                frameDrops.onUnseen()
            } else if (player.isPlaying) {
                player.videoDecoderCounters?.let { c ->
                    c.ensureUpdated()
                    val inStream = c.renderedOutputBufferCount.toLong() + c.droppedBufferCount + c.skippedOutputBufferCount
                    frameDrops.onCounters(inStream, c.droppedBufferCount.toLong(), player.currentPosition)
                }
            }
            nowPlaying.publish(
                LiveStats(
                    latencyMs = latency,
                    targetMs = decision?.targetMs ?: speedControl.targetMs(),
                    behindTargetMs = decision?.behindTargetMs?.takeIf { timed } ?: latency?.let { it - speedControl.targetMs() },
                    bufferMs = player.totalBufferedDuration,
                    // Media3 applies the live speed internally: playbackParameters keeps saying 1.0 meanwhile.
                    speed = decision?.speed ?: player.playbackParameters.speed,
                    desiredSpeed = decision?.desiredSpeed ?: 1f,
                    maxSpeed = prefs.catchUpSpeed,
                    state = decision?.state ?: CatchUpState.Steady,
                    lowLatency = prefs.lowLatency,
                    width = format?.width?.takeIf { it > 0 },
                    height = format?.height?.takeIf { it > 0 },
                    frameRate = frameRate,
                    bitrate = bitrate,
                    bandwidth = throughput,
                    droppedFrames = droppedFrames,
                    stalls = speedControl.stalls,
                    bytesLoaded = bytesLoaded,
                    clockCorrectionMs = clock.deviceAheadMs,
                    rawOffsetMs = offset,
                    programDriftMs = offset?.let(speedControl::driftMs),
                    timestampErrorMs = speedControl.timestampErrorMs(),
                    prefetch = prefetch,
                    channelLowLatency = streamHasPrefetch,
                    restriction = restriction,
                    target = speedControl.targetInfo(),
                    frameDrops = frameDrops.verdict(frameRate, throughput, bitrate),
                    playing = player.isPlaying,
                ),
            )
            // Paused: what was just told stays as it is. Over, with chat still waiting for it: looked at until chat is let go.
            if (!lateness.waiting) awaitPlay()
        }
    }

    /**
     * Media3 starts a live stream at the beginning of a segment, up to a segment (2 s) before the target. Skipping
     * the difference inside what's already buffered is instant and loads nothing; catching up would take ~20 s.
     */
    private fun skipToTarget() {
        val player = player
        val offset = player.currentLiveOffset.takeIf { it != C.TIME_UNSET } ?: return
        val skip = speedControl.startupSkipMs(offset, player.totalBufferedDuration)
        if (skip > 0) {
            skipping = true
            player.seekTo(player.currentPosition + skip)
        }
    }

    /** [newSession]: another channel; a reload of the same one keeps the counters and the governor's state. */
    private fun resetStats(newSession: Boolean, channel: String?) {
        skipOnReady = true
        streamHasPrefetch = null
        speedControl.reset(newSession, channel)
        frameDrops.reset()
        stallsSeen = speedControl.stalls
        if (newSession) {
            droppedFrames = 0
            bytesLoaded = 0
        }
    }

    /**
     * The notification's Mute: down to 0, or back up to the channel's level. Muting by any other way (the player
     * screen, lurk) shows here too.
     */
    private fun toggleMute() {
        nowPlaying.level.toggleMute(player)
        lurkOwesSound = false
    }

    /** What [followChoices] works with. */
    private data class WantedQuality(
        val choices: StreamChoices,
        val saver: app.ultraviolet.settings.DataSaverDecision,
        val limits: QualityLimits,
        /** For the debug log. */
        val name: String,
        val metered: Boolean,
        val remember: Boolean,
    )

    /** The notification's buttons as last set: lurking, muted. */
    private var buttonsShown: Pair<Boolean, Boolean>? = null

    /** The notification's buttons for the stream's lurk choice and the player's volume, if they changed. */
    private fun showMediaButtons() {
        val lurking = nowPlaying.choices.value.lurking
        val muted = player.volume == 0f
        if (buttonsShown == (lurking to muted)) return
        session?.setMediaButtonPreferences(mediaButtons(lurking, muted))
    }

    /**
     * Lurk (incognito; struck through when off), Close, then Mute (a speaker, struck through while muted). Each icon
     * shows the state, the name the action.
     */
    private fun mediaButtons(lurking: Boolean, muted: Boolean): List<CommandButton> {
        buttonsShown = lurking to muted
        return listOf(
            CommandButton.Builder(CommandButton.ICON_UNDEFINED)
                .setCustomIconResId(if (lurking) R.drawable.ic_media_lurk_on else R.drawable.ic_media_lurk_off)
                .setDisplayName(getString(if (lurking) R.string.notification_stop_lurking else R.string.notification_lurk))
                .setSessionCommand(LURK_COMMAND)
                .setSlots(CommandButton.SLOT_BACK, CommandButton.SLOT_OVERFLOW)
                .build(),
            CommandButton.Builder(CommandButton.ICON_UNDEFINED)
                .setCustomIconResId(R.drawable.ic_media_close)
                .setDisplayName(getString(R.string.notification_close))
                .setSessionCommand(CLOSE_COMMAND)
                .setSlots(CommandButton.SLOT_FORWARD, CommandButton.SLOT_OVERFLOW)
                .build(),
            CommandButton.Builder(if (muted) CommandButton.ICON_VOLUME_OFF else CommandButton.ICON_VOLUME_UP)
                .setDisplayName(getString(if (muted) R.string.notification_unmute else R.string.notification_mute))
                .setSessionCommand(MUTE_COMMAND)
                .setSlots(CommandButton.SLOT_OVERFLOW)
                .build(),
        )
    }

    /**
     * The notification's picture (Settings › Player): the session sees it in place of the item's artwork. The video
     * frame (Twitch's preview) is fetched again every [NotificationPicture.RENEW_MS].
     */
    private suspend fun followNotificationPicture() {
        val renewals = flow {
            while (true) {
                emit(System.currentTimeMillis() / NotificationPicture.RENEW_MS)
                delay(NotificationPicture.RENEW_MS)
            }
        }
        combine(uiSettings.prefs.map { it.notificationArtwork }.distinctUntilChanged(), renewals) { choice, renewal -> choice to renewal }
            .collect { (choice, renewal) ->
                host.metadataOverride = { metadata, item -> withPicture(metadata, item, choice, renewal) }
            }
    }

    private fun withPicture(metadata: MediaMetadata, item: MediaItem?, choice: NotificationArtwork, renewal: Long): MediaMetadata {
        // The item's own artwork is the channel's picture (what the screens set).
        val own = item?.mediaMetadata ?: metadata
        val url = NotificationPicture.url(
            choice,
            login = item?.mediaId,
            avatar = own.artworkUri?.toString(),
            gameId = own.extras?.getString(NotificationPicture.EXTRA_GAME_ID),
            renewal = renewal,
        )
        if (url == metadata.artworkUri?.toString() && metadata.artworkData == null) return metadata
        return metadata.buildUpon().setArtworkData(null, null).setArtworkUri(url?.toUri()).build()
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = session

    /** Swiping the app away from recents stops the stream. */
    override fun onTaskRemoved(rootIntent: Intent?) {
        pauseAllPlayersAndStopSelf()
        // The process can live on (a background lurk): left set, the stream would hold one of the lurk's lanes.
        nowPlaying.cleared()
    }

    override fun onDestroy() {
        lateness.look(null, null)
        callPause?.release()
        scope.cancel()
        nowPlaying.publish(null) // nobody updates it any more: a last "playing" would go on counting minutes
        if (::switcher.isInitialized) switcher.cancel()
        session?.run {
            player.release()
            release()
        }
        session = null
        super.onDestroy()
    }

    private companion object {
        /** A program-time jump this big is worth a line in the debug log. */
        const val DRIFT_LOG_MS = 1_000L
        const val BEHIND_LOG_MS = 2_000L

        val AUDIO_ATTRIBUTES: AudioAttributes =
            AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build()
        const val RESUME_AT_LIVE_AFTER_MS = 3_000L
        const val STATS_MS = 1_000L
        const val PICTURE_SETTLES_LOOKS = 3
        const val PURPOSE_COPY = "Stream copies"
        const val PURPOSE_RELOAD = "Reload"
        const val ACTION_LURK = "app.ultraviolet.LURK"
        const val ACTION_CLOSE = "app.ultraviolet.CLOSE"
        val LURK_COMMAND = SessionCommand(ACTION_LURK, Bundle.EMPTY)
        val CLOSE_COMMAND = SessionCommand(ACTION_CLOSE, Bundle.EMPTY)
        const val ACTION_MUTE = "app.ultraviolet.MUTE"
        val MUTE_COMMAND = SessionCommand(ACTION_MUTE, Bundle.EMPTY)
        /** What a controller outside this app may do: anything but choose what plays, how it looks and where it shows. */
        val OTHER_APPS_COMMANDS: Player.Commands = MediaSession.ConnectionResult.DEFAULT_PLAYER_COMMANDS.buildUpon()
            .removeAll(
                Player.COMMAND_SET_MEDIA_ITEM,
                Player.COMMAND_CHANGE_MEDIA_ITEMS,
                Player.COMMAND_SET_PLAYLIST_METADATA,
                Player.COMMAND_SET_TRACK_SELECTION_PARAMETERS,
                Player.COMMAND_SET_VIDEO_SURFACE,
            )
            .build()
    }
}
