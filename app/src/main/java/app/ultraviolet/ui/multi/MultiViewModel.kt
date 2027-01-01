package app.ultraviolet.ui.multi

import androidx.annotation.StringRes
import androidx.media3.common.Timeline
import app.ultraviolet.R
import app.ultraviolet.background.screenScope
import app.ultraviolet.channels.ChannelMemory
import app.ultraviolet.multi.MultiGroup
import app.ultraviolet.playback.StreamLevel
import app.ultraviolet.playback.seekToLatency
import app.ultraviolet.twitch.playback.LineUpJumps
import app.ultraviolet.twitch.playback.StreamLineUp
import android.content.Context
import androidx.annotation.OptIn
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.LoadEventInfo
import androidx.media3.exoplayer.source.MediaLoadData
import androidx.media3.exoplayer.upstream.DefaultBandwidthMeter
import app.ultraviolet.channels.ChannelDirectory
import app.ultraviolet.multi.MultiLayout
import app.ultraviolet.multi.MultiStreams
import app.ultraviolet.multi.MultiViewService
import app.ultraviolet.multi.MultiViewSetup
import app.ultraviolet.debug.DebugLog
import app.ultraviolet.playback.mediaMs
import app.ultraviolet.playback.stoppedOnPurpose
import app.ultraviolet.playback.streamUrl
import app.ultraviolet.settings.AwayAction
import app.ultraviolet.settings.PlayerUiPrefs
import app.ultraviolet.settings.awayAction
import app.ultraviolet.playback.LiveBandwidthMeter
import app.ultraviolet.playback.GovernedLoadControl
import app.ultraviolet.playback.LiveSpeedControl
import app.ultraviolet.playback.NowPlaying
import app.ultraviolet.playback.PlayerCommand
import app.ultraviolet.playback.PlaylistFilteringDataSource
import app.ultraviolet.playback.SyncedRenderersFactory
import app.ultraviolet.playback.Ear
import app.ultraviolet.playback.EarRouting
import app.ultraviolet.settings.PlaybackPrefs
import app.ultraviolet.settings.PlaybackSettings
import app.ultraviolet.settings.SettingsStore
import app.ultraviolet.playback.SteadyTrackSelector
import app.ultraviolet.playback.applyQualityLimits
import app.ultraviolet.playback.AdBlocker
import app.ultraviolet.playback.StreamSource
import app.ultraviolet.playback.ConnectionSink
import app.ultraviolet.playback.ConnectionStatus
import app.ultraviolet.playback.PlaybackResilience
import app.ultraviolet.playback.ResilientLoadErrorPolicy
import app.ultraviolet.playback.arrivalLagMs
import app.ultraviolet.twitch.playback.PlaybackException as TwitchPlaybackException
import app.ultraviolet.twitch.playback.ProgramTimeDrift
import app.ultraviolet.playback.AdBreakMode
import app.ultraviolet.playback.VideoLateness
import app.ultraviolet.ui.live.RaidUi
import app.ultraviolet.twitch.playback.BackupStreams
import app.ultraviolet.twitch.playback.RecordingStreams
import app.ultraviolet.twitch.playback.VideoPlaybackResolver
import app.ultraviolet.twitch.playback.BufferPolicy
import app.ultraviolet.twitch.playback.QualityLimits
import app.ultraviolet.twitch.playback.QualityPreference
import app.ultraviolet.twitch.playback.LowLatencyPlaylist
import app.ultraviolet.twitch.playback.PlaylistTail
import app.ultraviolet.twitch.playback.PlaybackResolver
import app.ultraviolet.twitch.playback.ServerClock
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import javax.inject.Inject

/** One stream of the multi-view as the screen shows it. */
data class TileUi(
    val login: String,
    val displayName: String = login,
    val avatarUrl: String? = null,
    val title: String? = null,
    /** Its category: for the event bars that only belong in one, and the extensions. */
    val gameId: String? = null,
    val gameName: String? = null,
    val viewers: Int? = null,
    val status: TileStatus = TileStatus.Loading,
    /**
     * An ad break is cut out (blocking on) and no ad-free backup copy fills it: the tile has nothing to show until it
     * ends. [adEndsAtMillis]: when, if Twitch said.
     */
    val adBreak: Boolean = false,
    val adEndsAtMillis: Long? = null,
    /** An ad break is filled by a backup copy of the stream (its quality, when known): the tile plays on. */
    val onBackup: Boolean = false,
    /** What fills it is the stream's recording, some 20 s behind live. */
    val onRecording: Boolean = false,
    val backupQuality: String? = null,
    /** "No connection" / "Reconnecting…" while the tile's PlaybackResilience works on it. */
    val connection: ConnectionStatus = ConnectionStatus.Ok,
    /** How far behind the broadcaster it plays (the latency the single stream's info boxes show), when known. */
    val latencyMs: Long? = null,
    /** A raid out of this channel, unless waved off. */
    val raid: RaidUi? = null,
)

/** Something that replaced or removed what was there, for as long as it can be taken back: [text] says what, about [name]. */
class MultiUndo(@StringRes val text: Int, val name: String?, val undo: suspend () -> Unit)

enum class TileStatus { Loading, Playing, Offline, Failed }

/**
 * Several streams at once. Each gets its own player in this view model (not the playback service; [MultiViewService]
 * holds the process while they play out of sight), with the same playlist handling as the main player: ads cut out or
 * filled from a backup copy, low-latency prefetch, the stepless catch-up. One or several are heard, each in both ears
 * or one ([Ear]); the others play muted. While more than one plays, all but the large one get at most 720p to spare
 * the connection and the decoders.
 */
@OptIn(UnstableApi::class)
@HiltViewModel
class MultiViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val store: MultiStreams,
    private val resolver: PlaybackResolver,
    private val videos: VideoPlaybackResolver,
    private val directory: ChannelDirectory,
    private val http: OkHttpClient,
    private val clock: ServerClock,
    private val settings: SettingsStore,
    private val playbackSettings: PlaybackSettings,
    private val nowPlaying: NowPlaying,
    private val session: app.ultraviolet.session.SessionStore,
    private val helix: app.ultraviolet.twitch.helix.HelixClient,
    private val saved: app.ultraviolet.channels.SavedChannels,
    private val network: app.ultraviolet.playback.NetworkMonitor,
    private val uiSettings: app.ultraviolet.settings.PlayerUiSettings,
    private val dataSaver: app.ultraviolet.settings.DataSaver,
    /** The twitch.tv login: a subscriber's or Turbo user's streams come without ads (StreamSource), as when single. */
    private val webLogin: app.ultraviolet.session.WebLoginStore,
    /** Ad breaks the broadcaster starts (Hermes), so a tile gets its backup copy ready before the ads arrive. */
    private val streamEvents: app.ultraviolet.live.LiveStreamEvents,
    private val liveExtras: app.ultraviolet.live.LiveExtrasPrefs,
    /** Minute-watched reports (Settings › Experimental), so drops, watch streaks and points count for tiles too. */
    private val watchReporter: app.ultraviolet.streaks.WatchReporter,
    private val raidJoiner: app.ultraviolet.live.RaidJoiner,
    private val channelPlayback: app.ultraviolet.channels.ChannelPlayback,
    /** So each channel's chat can wait while its tile is further behind than usual. */
    private val chatDelays: app.ultraviolet.chat.ChatDelays,
    private val dismissed: app.ultraviolet.ui.chat.DismissedBanners,
) : ViewModel(screenScope()) {
    private val _suggestions = MutableStateFlow<List<app.ultraviolet.twitch.helix.Stream>?>(null)
    /** Live channels to add: followed ones when logged in, saved ones as a guest (null while loading). */
    val suggestions: StateFlow<List<app.ultraviolet.twitch.helix.Stream>?> = _suggestions.asStateFlow()

    fun loadSuggestions() = viewModelScope.launch {
        val me = session.account
        val live = runCatching {
            if (me != null) helix.getAllFollowedStreams(me.userId)
            else directory.liveStreams(saved.current().map { it.id })
        }.getOrDefault(emptyList())
        _suggestions.value = live.sortedByDescending { it.viewerCount }
    }

    val setup: StateFlow<MultiViewSetup> = store.setup.stateIn(viewModelScope, SharingStarted.Eagerly, MultiViewSetup())

    /** Focus (the ⋮ menu; the same switch as in the player's): only the videos, the chat and what they need. */
    val focus: StateFlow<Boolean> = playbackSettings.prefs.map { it.focus }.stateIn(viewModelScope, SharingStarted.Eagerly, false)
    fun setFocus(on: Boolean) = viewModelScope.launch { playbackSettings.setFocus(on) }

    private val _tiles = MutableStateFlow<List<TileUi>>(emptyList())
    val tiles: StateFlow<List<TileUi>> = _tiles.asStateFlow()

    /**
     * [ads]: the tile's own AdBlocker (with its own BackupStreams): as the single stream's, it fills ad breaks with
     * an ad-free copy of the stream, in place or by playing that copy outright until the break is over.
     */
    private class Tile(
        val login: String,
        val player: ExoPlayer,
        val speed: LiveSpeedControl,
        val ads: AdBlocker,
        val routing: EarRouting,
        /** How loud it plays while heard: the channel's own volume (ChannelPlayback), over 100% too. */
        val level: StreamLevel,
        /** Its own scope for [resilience] (network, ad break ends), cancelled with the tile. */
        val scope: CoroutineScope,
        val resilience: PlaybackResilience,
        val lateness: VideoLateness,
        var job: Job? = null,
        /** Its minutes, as WatchReporter counts them. */
        var watch: AutoCloseable? = null,
    ) {
        fun release() {
            lateness.look(null, null)
            watch?.close()
            job?.cancel()
            scope.cancel()
            player.release()
            ads.close()
        }

        /** The stream went offline and the tile stopped: no retries until it is loaded again. */
        @Volatile var ended = false

        /** How far behind its broadcaster it plays; null while it doesn't, or isn't measured. */
        val latencyMs: Long? get() = speed.last?.let { d -> d.behindTargetMs?.let { d.targetMs + it } }?.takeIf { player.isPlaying }

        /** How much of the stream its playlist holds. */
        val windowMs: Long?
            get() = player.currentTimeline.takeIf { !it.isEmpty }?.getWindow(player.currentMediaItemIndex, Timeline.Window())?.durationMs?.takeIf { it != C.TIME_UNSET }

        fun jumpToTarget() {
            player.seekToLatency(speed.targetPhoneMs())
            speed.onSeek()
        }
    }
    private val players = LinkedHashMap<String, Tile>()
    /** Read on the players' loader threads too (see rewrite). */
    @Volatile private var prefs = PlaybackPrefs()
    private var memory = ChannelMemory()
    @Volatile private var blockAds = false
    /** Settings › Keep playing during ads: fill breaks with a backup copy. */
    @Volatile private var keepPlaying = true
    /** False while the tiles are paused or stopped (left the app per Settings, covered by another screen, Stop). */
    private var started = true
    /**
     * What the streams do while the multi-view is out of sight (Settings › Picture-in-picture & background, as for
     * a single stream); null while it's on screen.
     */
    private var away: AwayAction? = null
        set(value) {
            field = value
            inSight.value = value == null
        }
    /** The multi-view is on screen ([away] null): only then are the tiles' titles and viewer counts refreshed. */
    private val inSight = MutableStateFlow(true)
    private val uiPrefs = uiSettings.prefs.stateIn(viewModelScope, SharingStarted.Eagerly, PlayerUiPrefs())
    /** The quality limit for the network in use (Wi-Fi / mobile data setting); small tiles get 720p on top. */
    private var networkLimits = QualityLimits()
    /** The data saver has the tiles stopped (metered network). */
    private var stoppedForData = false
    private val jumps = LineUpJumps()
    private var lineUpJob: Job? = null

    init {
        store.playing.value = true
        // Holds the process while the streams play out of sight (app left, screen off).
        MultiViewService.start(context)
        viewModelScope.launch { store.stopRequests.collect { stopFromNotification() } }
        viewModelScope.launch { app.ultraviolet.playback.SleepTimer.expired.collect { stopFromNotification() } }
        // The single stream (channel screen / mini player) would play on top: one sound at a time.
        nowPlaying.send(PlayerCommand.Stop)
        viewModelScope.launch {
            combine(settings.blockAds, settings.keepPlayingDuringAds) { block, keep -> block to keep }.collect { (block, keep) ->
                blockAds = block
                keepPlaying = keep
                players.values.forEach { it.ads.setPolicy(it.login, block, keep) }
            }
        }
        viewModelScope.launch {
            playbackSettings.prefs.collect { p ->
                val volumeChanged = p.volume != prefs.volume
                prefs = p
                players.values.forEach { it.speed.configure(p.latencyMode, p.catchUpSpeed) }
                // The tiles may have been set up before the stored volume was read.
                if (volumeChanged) applyAudioAndQuality(setup.value)
            }
        }
        viewModelScope.launch {
            channelPlayback.saved.collect {
                memory = it
                applyAudioAndQuality(setup.value)
            }
        }
        viewModelScope.launch { setup.collect(::sync) }
        // A tile whose stream couldn't be found for lack of a network has nothing its resilience could restart:
        // looked for again once the network is back.
        viewModelScope.launch {
            network.state.map { it.online }.distinctUntilChanged().drop(1).collect { online ->
                if (online) players.values.filter { it.player.mediaItemCount == 0 && tileUi(it.login)?.status == TileStatus.Failed }.forEach { retry(it.login) }
            }
        }
        // Each tile's latency (as the single stream's info boxes): only while the multi-view is on screen.
        viewModelScope.launch {
            while (true) {
                inSight.first { it }
                players.values.forEach { t ->
                    t.lateness.look(t.login, t.player.takeIf { !t.ended })
                    val latency = t.latencyMs
                    setTile(t.login) { if (it.latencyMs == latency) it else it.copy(latencyMs = latency) }
                }
                lineUp()
                delay(STATS_MS)
            }
        }
        viewModelScope.launch {
            combine(network.onlineStates(), uiSettings.prefs, dataSaver.decisions) { net, ui, saver ->
                QualityPreference.forNetwork(net.metered, ui.wifiQuality, ui.mobileQuality).limits
                    // Audio only doesn't make sense for a wall of videos: the lowest video instead.
                    .let { if (it.audioOnly) QualityLimits(maxHeight = AUDIO_ONLY_TILE_HEIGHT) else it }
                    // The day's mobile data limit asking for sound only: the lowest video on tiles too.
                    .copy(maxBitrate = if (saver.audioOnly) app.ultraviolet.settings.DataSaverDecision.LOWEST_BITRATE else saver.maxVideoBitrate)
            }.collect {
                networkLimits = it
                applyAudioAndQuality(setup.value)
            }
        }
        // Settings › Data saver stops streams on metered networks: every tile stops loading, and starts again after.
        viewModelScope.launch {
            dataSaver.decisions.collect { d ->
                stoppedForData = d.stopStreams
                players.values.forEach { t ->
                    // The tile's resilience leaves a stream stopped for data alone (no restart when back online).
                    setTile(t.login) { tile ->
                        when {
                            d.stopStreams -> tile.copy(connection = ConnectionStatus.DataSaver)
                            tile.connection == ConnectionStatus.DataSaver -> tile.copy(connection = ConnectionStatus.Ok)
                            else -> tile
                        }
                    }
                    if (d.stopStreams) t.player.stop()
                    else if (started && t.player.playbackState == Player.STATE_IDLE && t.player.mediaItemCount > 0) { t.player.prepare(); t.player.play() }
                }
                publishPlaying()
            }
        }
    }

    /** Any of the streams plays, or loads to play. */
    val plays: StateFlow<Boolean> = store.playingLogins.map { it.isNotEmpty() }.stateIn(viewModelScope, SharingStarted.Eagerly, false)

    /** The player of [login]'s tile, while it has one. */
    fun player(login: String): Player? = players[login]?.player

    fun add(login: String) = viewModelScope.launch { store.add(login) }
    fun remove(login: String) = viewModelScope.launch { store.remove(login) }
    fun move(login: String, to: Int) = viewModelScope.launch { store.move(login, to) }
    fun setLayout(layout: MultiLayout) = viewModelScope.launch { store.setLayout(layout) }
    /** Only [login] heard. */
    fun listenTo(login: String) = viewModelScope.launch { store.setAudio(login) }
    /** [login] heard along with the others, or muted. */
    fun setHeard(login: String, on: Boolean) = viewModelScope.launch { store.setHeard(login, on) }
    fun setEar(login: String, ear: Ear) = viewModelScope.launch { store.setEar(login, ear) }

    /** Two or more heard: the first to the left ear, the second to the right (more alternate); again: both ears. */
    fun splitEars() = viewModelScope.launch { store.splitEars() }

    /** [login]'s tile shows [new] instead, heard as it was. */
    fun replace(login: String, new: String) = viewModelScope.launch { store.replace(login, new) }

    /** "Go now" on [tile]'s raid: Twitch counts the user in (while it is still to go), and the raided channel takes the tile. */
    fun goWithRaid(tile: TileUi) {
        val r = tile.raid ?: return
        if (!r.gone) raidJoiner.goAlong(r.raid)
        dismissed.add(r.key)
        replace(tile.login, r.raid.targetLogin)
    }

    /** [tile]'s raid waved off: its banner goes, and it isn't followed. */
    fun dismissRaid(tile: TileUi) {
        val r = tile.raid ?: return
        if (!r.gone) raidJoiner.stayBehind(r.raid)
        dismissed.add(r.key)
    }

    private val _undo = MutableStateFlow<MultiUndo?>(null)
    /** What a reset, or opening or deleting a group, did, while it can still be undone (a few seconds), else null. */
    val undo: StateFlow<MultiUndo?> = _undo.asStateFlow()
    private var undoJob: Job? = null

    /** Shows what [change] returns for a few seconds (null: nothing to undo). */
    private fun undoable(change: suspend () -> MultiUndo?) {
        undoJob?.cancel()
        _undo.value = null
        // The change itself isn't part of the job: a second one right after must not cancel it halfway.
        viewModelScope.launch {
            val undo = change() ?: return@launch
            undoJob?.cancel()
            undoJob = launch {
                _undo.value = undo
                delay(UNDO_MS)
                _undo.value = null
            }
        }
    }

    fun undoNow() {
        val undo = _undo.value ?: return
        undoJob?.cancel()
        _undo.value = null
        viewModelScope.launch { undo.undo() }
    }

    /** One tap: every stream goes and the layout is back to the default; [undoNow] brings it back for a moment. */
    fun reset() = undoable {
        val before = store.reset()
        if (before.logins.isEmpty()) null else MultiUndo(R.string.multi_reset_done, null) { store.restore(before) }
    }

    /** Saved groups of streams; null until they are read. */
    val groups: StateFlow<List<MultiGroup>?> = store.groups.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    fun saveGroup(name: String) = viewModelScope.launch { store.saveGroup(name) }

    /** [group]'s streams take the place of what is shown. */
    fun openGroup(group: MultiGroup) = undoable {
        val before = store.openGroup(group)
        if (before.logins.isEmpty() || before == group.setup) null
        else MultiUndo(R.string.multi_group_opened, group.name) { store.restore(before) }
    }

    fun deleteGroup(group: MultiGroup) = undoable {
        store.deleteGroup(group.name)
        MultiUndo(R.string.multi_group_deleted, group.name) { store.restoreGroup(group) }
    }

    private val _live = MutableStateFlow<Set<String>?>(null)
    /** Which of the saved groups' channels are live (null: not known yet), looked up when the list opens. */
    val live: StateFlow<Set<String>?> = _live.asStateFlow()

    fun lookUpGroups() = viewModelScope.launch {
        val logins = (groups.value ?: return@launch).flatMap { it.setup.logins }.distinct()
        if (logins.isEmpty()) return@launch
        runCatching { directory.liveStreams(directory.users(logins).map { it.id }) }
            .onSuccess { streams -> _live.value = streams.map { it.userLogin.lowercase() }.toSet() }
    }

    /** How loud [login]'s tile plays while it is heard. */
    fun level(login: String): StreamLevel? = players[login]?.level

    /** Its volume slider was let go at [volume]. */
    fun saveVolume(login: String, volume: Float) = viewModelScope.launch { channelPlayback.chooseVolume(login, volume, playbackSettings) }

    /** Hold the streams at the same moment of the event they show, or let each play as close to live as it can. */
    fun setLinedUp(on: Boolean) = viewModelScope.launch {
        store.setLinedUp(on)
        lineUpSoon(0)
    }

    /** [login] shows the event too early: it plays [byMs] later (negative: earlier) against the others. */
    fun nudge(login: String, byMs: Long) = viewModelScope.launch {
        store.nudge(login, byMs)
        lineUpSoon(NUDGE_SETTLE_MS)
    }

    /** After a change: every stream goes to its new place at once instead of gliding there, once the taps stop. */
    private fun lineUpSoon(afterMs: Long) {
        lineUpJob?.cancel()
        lineUpJob = viewModelScope.launch {
            delay(afterMs)
            // (The changed setup may still be on its way here.)
            val s = store.current()
            jumps.expect(s.logins)
            lineUp(s)
        }
    }

    /**
     * Tells each stream how far behind live to play so all show the same moment (StreamLineUp), and jumps there with one
     * that is too far off to get there by playing faster or slower. Not lined up: each by itself again.
     */
    private fun lineUp(s: MultiViewSetup = setup.value) {
        val now = android.os.SystemClock.elapsedRealtime()
        // One that is offline or failed keeps nobody waiting.
        val playing = players.values.filter { t ->
            val status = tileUi(t.login)?.status
            !t.ended && t.login in s.logins && status != TileStatus.Offline && status != TileStatus.Failed
        }
        if (!s.linedUp || playing.size < 2) {
            players.values.forEach { t ->
                if (t.speed.lineUpMs == null) return@forEach
                t.speed.lineUpMs = null
                val behind = t.latencyMs?.let { it - t.speed.targetMs() }
                if (behind != null && behind > JUMP_BACK_MS) t.jumpToTarget()
            }
            return
        }
        val aims = StreamLineUp.aims(playing.map { t -> StreamLineUp.Stream(t.login, t.speed.ownTargetMs(), s.delays[t.login] ?: 0, StreamLineUp.cap(t.windowMs)) })
        playing.forEach { t ->
            val aim = aims.getValue(t.login)
            t.speed.lineUpMs = aim
            // A stream waiting out an ad break, or in its recording, is where it is on purpose.
            val off = t.latencyMs?.takeIf { t.ads.adBreak.value == null }?.let { it - aim }
            if (jumps.check(t.login, off, now)) {
                DebugLog.log("multi", "Lining up: ${t.login} jumps from ${off!! + aim} to $aim ms behind live")
                t.jumpToTarget()
            }
        }
    }

    /** The data saver stopped the tiles: they play on this metered network after all. */
    fun playAnyway() = dataSaver.allowForNow()

    fun retry(login: String) {
        val tile = players[login] ?: return
        tile.job?.cancel()
        tile.job = start(tile)
    }

    private fun start(tile: Tile): Job = viewModelScope.launch {
        launch { followInfo(tile.login) }
        launch { followAds(tile) }
        load(tile)
    }

    /** The tile's ad breaks: what it shows, and the copy its player plays (the backup's, then the stream's again). */
    private suspend fun followAds(tile: Tile) = coroutineScope {
        launch {
            tile.ads.adBreak.collect { b ->
                val cut = b != null && b.blocked && b.mode == AdBreakMode.Paused
                val filled = b != null && b.mode == AdBreakMode.Replaced
                // Waiting, or behind live, on purpose: says nothing about the connection, and nothing to catch up on.
                tile.speed.ignoreStalls = cut || b?.recording == true
                tile.speed.hold = b?.recording == true
                setTile(tile.login) {
                    it.copy(adBreak = cut, adEndsAtMillis = b?.endsAtMillis?.takeIf { cut }, onBackup = filled, onRecording = b?.recording == true, backupQuality = b?.backupQuality?.takeIf { filled })
                }
            }
        }
        launch { tile.ads.switches.collect { url -> switchTo(tile, url) } }
        launch {
            tile.ads.restarts.collect { immediate ->
                // As the single stream: start over from live when the policy changed mid-break, or when a cut break
                // ended and the player stayed stuck.
                if (!immediate) {
                    delay(4_000)
                    if (tile.player.isPlaying || !tile.player.playWhenReady) return@collect
                }
                // Stopped meanwhile, or over: it starts from live anyway once it is started again.
                if (tile.ended || tile.player.stoppedOnPurpose) return@collect
                val url = tile.player.currentMediaItem?.streamUrl
                if (immediate && url != null) {
                    tile.ads.keepSession(url)
                    switchTo(tile, url)
                    return@collect
                }
                tile.player.seekToDefaultPosition()
                tile.player.prepare()
                if (started) tile.player.play()
            }
        }
    }

    /** Plays another copy of the stream (a backup during a break, the stream itself after it) from its live edge. */
    private fun switchTo(tile: Tile, url: String) {
        if (tile.ended) return // the stream is over: load() brings it back, with its ad blocker reset
        tile.speed.forgetOffset() // the other copy's timeline: measured afresh at the live edge
        // Stopped: the copy is only set, and loads when the tiles start again. Preparing it here would start it
        // (a stop leaves the player's play-when-ready on).
        val stopped = tile.player.stoppedOnPurpose
        tile.player.setMediaItem(mediaItem(tile, url))
        if (stopped) return
        tile.player.prepare()
        if (started) tile.player.play()
    }

    private fun mediaItem(tile: Tile, url: String): MediaItem = MediaItem.Builder()
        .setMediaId(tile.login)
        .setUri(url)
        .setMimeType(MimeTypes.APPLICATION_M3U8)
        .setLiveConfiguration(liveConfiguration(tile.speed))
        .build()

    private fun liveConfiguration(speed: LiveSpeedControl) =
        MediaItem.LiveConfiguration.Builder().setTargetOffsetMs(speed.targetMs()).build()

    /**
     * [login]'s stream URL by the single stream's rules: the login's token first (ad-free for a subscriber or Turbo),
     * the proxy if set up. The tile's ad blocker learns whether ads are possible, and only then prepares a backup.
     */
    private suspend fun streamUrl(login: String, ads: AdBlocker): String {
        webLogin.awaitLoaded()
        val resolved = StreamSource.resolve(login, resolver, settings.proxy.first(), webLogin.login.value, webLogin.benefits)
        ads.setAdFree(login, resolved.adFree)
        return resolved.playback.masterPlaylistUrl
    }

    /**
     * The app went out of sight ([screenOff]: the screen turned off) with the multi-view open: the streams do as
     * Settings › Picture-in-picture & background says. Lurk with sound (the default): lowest quality, heard as
     * before; Keep playing: the heard ones go on as they are and the muted ones drop to the lowest quality (nobody
     * sees them); Lurk: all muted, lowest quality; Pause / Stop: as before this setting, until back.
     */
    fun onLeft(screenOff: Boolean) {
        val action = uiPrefs.value.awayAction(screenOff)
        away = action
        when (action) {
            AwayAction.Pause, AwayAction.Stop -> halt(stop = action == AwayAction.Stop)
            else -> applyAudioAndQuality(setup.value)
        }
        DebugLog.log("multi", "Multi-view away (${if (screenOff) "screen off" else "left the app"}): $action")
    }

    /** Another screen of the app on top (a channel opened from a tile): its stream plays, these pause. */
    fun onCovered() {
        away = AwayAction.Pause
        halt(stop = false)
    }

    /** Back on screen: as it was; paused or stopped streams start again at live. */
    fun onBack() {
        if (away == null && started) return
        away = null
        if (!started) {
            started = true
            publishPlaying()
            MultiViewService.start(context)
            players.values.forEach {
                if (it.player.mediaItemCount == 0) return@forEach
                it.player.seekToDefaultPosition()
                jumps.expect(listOf(it.login))
                if (it.player.playbackState == Player.STATE_IDLE && !stoppedForData) it.player.prepare()
                it.player.play()
            }
        }
        applyAudioAndQuality(setup.value)
    }

    /** The notification's Stop: nothing plays (or loads) until the multi-view is on screen again. */
    private fun stopFromNotification() {
        if (away == null) away = AwayAction.Stop // on screen under the notification shade: back = the next start
        halt(stop = true)
    }

    /** Tells which tiles play ([MultiStreams.playingLogins]): not one that is offline or couldn't be loaded, and none the data saver stopped. */
    private fun publishPlaying() {
        val idle = _tiles.value.filter { it.status == TileStatus.Offline || it.status == TileStatus.Failed }.map { it.login }.toSet()
        store.playingLogins.value =
            if (started && !stoppedForData) players.values.filter { !it.ended && it.login !in idle }.map { it.login }.toSet() else emptySet()
    }

    private fun halt(stop: Boolean) {
        started = false
        publishPlaying()
        players.values.forEach { if (stop) it.player.stop() else it.player.pause() }
        MultiViewService.stop(context)
    }

    private fun sync(s: MultiViewSetup) {
        // Gone from the list: release.
        (players.keys - s.logins.toSet()).forEach { login ->
            players.remove(login)?.release()
            jumps.forget(login)
        }
        // New: a player each, then find the stream.
        s.logins.filter { it !in players }.forEach { login ->
            val tile = newTile(login)
            players[login] = tile
            tile.watch = watchReporter.track(login, { tileRank(login) }) { !tile.ended && tile.player.isPlaying }
            tile.job = start(tile)
        }
        _tiles.update { old -> s.logins.map { login -> old.firstOrNull { it.login == login } ?: TileUi(login) } }
        publishPlaying()
        applyAudioAndQuality(s)
    }

    private fun applyAudioAndQuality(s: MultiViewSetup) {
        val heard = if (away == AwayAction.Lurk) emptySet() else s.heard
        val big = if (s.layout == MultiLayout.Focus) s.logins.firstOrNull() else s.logins.getOrNull(s.audio)
        val several = s.logins.size > 1
        // Out of sight: no picture to show, so the lowest quality, except for the streams heard while keeping on.
        val lowest = away != null
        // The data saver's cap is for the whole connection: shared between the tiles.
        val shared = networkLimits.maxBitrate?.let { networkLimits.copy(maxBitrate = it / s.logins.size.coerceAtLeast(1)) } ?: networkLimits
        players.values.forEach { t ->
            t.level.set(memory.volume(t.login) ?: prefs.volume)
            t.player.volume = if (t.login in heard) t.level.playerVolume else 0f
            t.routing.ear = s.ear(t.login)
            val limit = several && t.login != big
            val cap = when {
                lowest && (t.login !in heard || away != AwayAction.KeepPlaying) -> AUDIO_ONLY_TILE_HEIGHT
                limit -> SMALL_TILE_HEIGHT
                else -> null
            }
            t.player.applyQualityLimits(shared.cappedAt(cap))
            if (stoppedForData && t.player.playbackState != Player.STATE_IDLE) t.player.stop()
        }
    }

    /** Credited by WatchReporter after the main player: the heard tiles first, then in layout order. */
    private fun tileRank(login: String): Int {
        val s = setup.value
        val index = s.logins.indexOf(login).coerceAtLeast(0)
        return (if (login in s.heard) app.ultraviolet.streaks.WatchReporter.RANK_TILE_HEARD else app.ultraviolet.streaks.WatchReporter.RANK_TILE) + index
    }

    /** Name, avatar, title and viewers of [login], kept up to date while its tile is there. */
    private suspend fun followInfo(login: String) {
        val user = directory.userOnceReachable(login) ?: return
        setTile(login) { it.copy(displayName = user.displayName, avatarUrl = user.profileImageUrl.ifBlank { null }) }
        // Twitch announces ad breaks the broadcaster runs: the tile's backup search starts then (as the single
        // stream's does, ChannelLiveViewModel), not only once the ads reach the playlist.
        coroutineScope {
            launch {
                var ending: Job? = null
                streamEvents.playback(user.id).collect { e ->
                    when (e) {
                        is app.ultraviolet.twitch.live.PlaybackEvent.Commercial -> players[login]?.ads?.breakAnnounced(login, e.lengthSeconds)
                        // As the single stream (ChannelLiveEffects): what's buffered plays out, then the tile stops.
                        is app.ultraviolet.twitch.live.PlaybackEvent.StreamDown -> {
                            if (ending?.isActive != true) ending = launch { endTile(login) }
                        }
                        is app.ultraviolet.twitch.live.PlaybackEvent.StreamUp -> {
                            ending?.cancel()
                            if (players[login]?.ended == true || tileUi(login)?.status == TileStatus.Offline) {
                                DebugLog.log("multi", "Tile's stream came up again: loading it")
                                viewModelScope.launch { retry(login) }
                            }
                        }
                        else -> Unit
                    }
                }
            }
            launch { watchRaids(login, user.id) }
            while (true) {
                // Out of sight nobody reads them: no request until the multi-view is back (then one at once).
                inSight.first { it }
                runCatching { directory.stream(user) }.getOrNull()?.let { s ->
                    setTile(login) { it.copy(title = s.title, viewers = s.viewerCount, gameId = s.gameId, gameName = s.gameName) }
                }
                delay(STREAM_INFO_MS)
            }
        }
    }

    /** Raids out of [login]'s channel: the banner over the tiles, and with Follow raids on the raided channel takes the tile. */
    private suspend fun watchRaids(login: String, channelId: String) = app.ultraviolet.ui.live.watchRaids(
        channelId, streamEvents.raids(channelId), liveExtras.followRaids, inSight, dismissed,
        ownChannel = { session.account?.userId == channelId },
        onShown = { raid -> setTile(login) { it.copy(raid = raid) } },
        onGoAlong = raidJoiner::goAlong,
        onFollow = { to ->
            DebugLog.log("multi", "Tile followed a raid")
            store.replace(login, to)
        },
    )

    /** [login]'s stream went offline: it plays out what it has (at most [StreamEnd.PLAY_OUT_MS]), then stops. */
    private suspend fun endTile(login: String) {
        val at = System.currentTimeMillis()
        while (System.currentTimeMillis() - at < app.ultraviolet.ui.live.StreamEnd.PLAY_OUT_MS) {
            val p = players[login]?.player ?: return
            if (app.ultraviolet.ui.live.StreamEnd.playedOut(p.playbackState, p.playerError != null)) break
            delay(app.ultraviolet.ui.live.StreamEnd.CHECK_MS)
        }
        val tile = players[login] ?: return
        tile.ended = true
        tile.player.stop()
        // Nothing left to restart: the tile's resilience (network back) and the data saver restart only a player
        // that still has its stream. It comes back through load() (stream up again, Try again).
        tile.player.clearMediaItems()
        setTile(login) { it.copy(status = TileStatus.Offline, adBreak = false, onBackup = false, onRecording = false) }
        publishPlaying()
        DebugLog.log("multi", "Tile's stream ended: stopped")
    }

    private suspend fun load(tile: Tile) {
        tile.ended = false
        jumps.expect(listOf(tile.login))
        // Try again after the tile's resilience gave up: it starts counting again, and "Failed" is over.
        tile.resilience.forgetFailures()
        setTile(tile.login) {
            it.copy(
                status = TileStatus.Loading, adBreak = false, adEndsAtMillis = null, onBackup = false, onRecording = false, backupQuality = null,
                connection = if (it.connection is ConnectionStatus.Failed) ConnectionStatus.Ok else it.connection,
            )
        }
        publishPlaying()
        // A fresh start of the stream: its ad blocker forgets the previous one (and any backup copy).
        tile.ads.reset()
        tile.ads.setPolicy(tile.login, blockAds, keepPlaying)
        val url = try {
            streamUrl(tile.login, tile.ads)
        } catch (e: CancellationException) {
            throw e
        } catch (_: TwitchPlaybackException.Offline) {
            setTile(tile.login) { it.copy(status = TileStatus.Offline) }
            publishPlaying()
            return
        } catch (_: Exception) {
            setTile(tile.login) { it.copy(status = TileStatus.Failed) }
            publishPlaying()
            return
        }
        tile.player.setMediaItem(mediaItem(tile, url))
        // The tiles stopped or paused meanwhile (Stop, another screen on top, the data saver): the stream is set,
        // and starts with the others (onBack, the data saver). Preparing it now would load it, and after a stop play it.
        if (started && !stoppedForData) {
            tile.player.prepare()
            tile.player.play()
        }
        setTile(tile.login) { it.copy(status = TileStatus.Playing, connection = if (stoppedForData) ConnectionStatus.DataSaver else it.connection) }
    }

    private fun tileUi(login: String): TileUi? = _tiles.value.firstOrNull { it.login == login }

    private fun setTile(login: String, change: (TileUi) -> TileUi) =
        _tiles.update { list -> list.map { if (it.login == login) change(it) else it } }

    private fun newTile(login: String): Tile {
        val tail = PlaylistTail()
        // Its own backup search too: BackupStreams keeps one channel's copies at a time (forgetOthers).
        // Tiles can't swap players seamlessly, so a backup in another quality is spliced in rather than switched to.
        val ads = AdBlocker(BackupStreams(resolver, http), RecordingStreams(http, videos), http).apply {
            seamlessSwitching = false
            setPolicy(login, blockAds, keepPlaying)
        }
        lateinit var player: ExoPlayer
        val routing = EarRouting()
        val level = StreamLevel()
        // A tile: a little more room than the single player (LatencyGovernor), floor from its own playlists.
        // Twitch's program times jump when the streamer reconnects: corrected for, as for the single stream.
        val programTimes = ProgramTimeDrift()
        val speed = LiveSpeedControl(clock, tile = true, drift = programTimes) { viewModelScope.launch { player.seekToDefaultPosition() } }
        val dataSources = PlaylistFilteringDataSource.Factory(
            DefaultDataSource.Factory(context, OkHttpDataSource.Factory(http)),
        ) { url, text ->
            // As the single stream: an ad break's own playlists say nothing about how close to live the stream plays.
            rewrite(ads, url, text, tail, programTimes).also { speed.observeMediaPlaylist(text, duringBreak = ads.adBreak.value != null) }
        }
        // As the single stream: no network, an expired token, a broken stream are worked through (PlaybackResilience),
        // with "No connection" / "Reconnecting…" on the tile and "Try again" once it gives up.
        val tileScope = CoroutineScope(viewModelScope.coroutineContext + SupervisorJob(viewModelScope.coroutineContext[Job]))
        val sink = object : ConnectionSink {
            override val current: ConnectionStatus get() = tileUi(login)?.connection ?: ConnectionStatus.Ok
            override fun publish(status: ConnectionStatus) {
                setTile(login) { if (status is ConnectionStatus.Failed) it.copy(connection = status, status = TileStatus.Failed) else it.copy(connection = status) }
                if (status is ConnectionStatus.Failed) publishPlaying()
            }
        }
        lateinit var resilience: PlaybackResilience
        val errorPolicy = ResilientLoadErrorPolicy(onNetworkError = { attempt -> resilience.onNetworkRetry(attempt) })
        speed.configure(prefs.latencyMode, prefs.catchUpSpeed)
        val bandwidth = LiveBandwidthMeter(DefaultBandwidthMeter.getSingletonInstance(context).bitrateEstimate)
        player = ExoPlayer.Builder(context)
            .setRenderersFactory(SyncedRenderersFactory(context, routing, level))
            .setMediaSourceFactory(DefaultMediaSourceFactory(dataSources).setLoadErrorHandlingPolicy(errorPolicy))
            .setLivePlaybackSpeedControl(speed)
            .setBandwidthMeter(bandwidth)
            .setTrackSelector(SteadyTrackSelector(context))
            .setWakeMode(C.WAKE_MODE_NETWORK) // screen off: keeps the CPU and Wi-Fi up while it plays
            .setLoadControl(GovernedLoadControl(BufferPolicy.TILE) { after -> speed.startThresholdMs(BufferPolicy.TILE, after) })
            .build()
        player.volume = 0f
        resilience = PlaybackResilience(
            currentPlayer = { player },
            scope = tileScope,
            network = network,
            status = sink,
            adBlocker = ads,
            speedControl = speed,
            mode = { prefs.latencyMode to prefs.catchUpSpeed },
            freshUrl = { name -> streamUrl(name, ads) },
            withLiveConfiguration = { item -> item.buildUpon().setLiveConfiguration(liveConfiguration(speed)).build() },
        )
        resilience.start()
        player.addAnalyticsListener(object : AnalyticsListener {
            override fun onLoadCompleted(eventTime: AnalyticsListener.EventTime, loadEventInfo: LoadEventInfo, mediaLoadData: MediaLoadData) {
                mediaLoadData.mediaMs()?.let { bandwidth.onSegmentLoaded(loadEventInfo.bytesLoaded, loadEventInfo.loadDurationMs, it) }
                resilience.onLoadCompleted()
                // How late the live edge's segments arrive: what bounds the latency (not during a break).
                if (ads.adBreak.value == null) {
                    arrivalLagMs(eventTime, loadEventInfo, mediaLoadData, clock.deviceAheadMs ?: 0, programTimes)?.let(speed::onArrival)
                }
            }
        })
        player.addListener(object : Player.Listener {
            override fun onPlaybackStateChanged(playbackState: Int) {
                if (players[login]?.ended == true) return
                resilience.onPlaybackStateChanged(playbackState)
                // Given up, and playing again without Try again (the network or the data saver brought it back).
                if (playbackState == Player.STATE_READY && tileUi(login)?.status == TileStatus.Failed) {
                    setTile(login) { it.copy(status = TileStatus.Playing) }
                    publishPlaying()
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                if (players[login]?.ended == true) return // the stream is over: nothing to come back to
                // Fell out of the live window, an ad break left it without segments, an expired token, no network.
                resilience.onPlayerError(error)
            }
        })
        val lateness = VideoLateness(chatDelays, ads, speed)
        player.addListener(object : Player.Listener {
            override fun onPositionDiscontinuity(oldPosition: Player.PositionInfo, newPosition: Player.PositionInfo, reason: Int) {
                if (reason == Player.DISCONTINUITY_REASON_SEEK) lateness.onSeek(oldPosition, newPosition)
            }

            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) = lateness.onJump()
        })
        return Tile(login, player, speed, ads, routing, level, tileScope, resilience, lateness)
    }

    /**
     * Ads handled by the tile's AdBlocker (cut, or filled from a backup copy, when blocking is on), then Twitch's
     * low-latency segments and a realistic reload interval. Runs on the player's loader threads.
     */
    private fun rewrite(ads: AdBlocker, url: String, text: String, tail: PlaylistTail, programTimes: ProgramTimeDrift): String {
        val filtered = ads.process(url, text, lowLatency = prefs.lowLatency)
        val main = !ads.isBackupCopy(url)
        if ("#EXT-X-STREAM-INF" in text) {
            if (main) programTimes.reset() // a new timeline for Media3: its program times start over
            return LowLatencyPlaylist.markIndependentSegments(filtered)
        }
        val out = LowLatencyPlaylist.tightenTargetDuration(
            tail.hold("${ads.numbering} $url", if (prefs.lowLatency) LowLatencyPlaylist.addPrefetchSegments(filtered) else filtered),
        )
        // Not during a break: its playlists are timed by the ad server.
        if (main) programTimes.onPlaylist(out, if (ads.adBreak.value != null) null else System.currentTimeMillis() - (clock.deviceAheadMs ?: 0L))
        return out
    }

    override fun onCleared() {
        store.playing.value = false
        store.playingLogins.value = emptySet()
        MultiViewService.stop(context)
        players.values.forEach { it.release() }
        players.clear()
    }

    private companion object {
        const val STREAM_INFO_MS = 60_000L
        /** How often the tiles' latency is read while the multi-view is on screen. */
        const val STATS_MS = 2_000L
        const val SMALL_TILE_HEIGHT = 720
        const val AUDIO_ONLY_TILE_HEIGHT = 160
        const val UNDO_MS = 6_000L
        /** The streams line up anew this long after the last tap on a tile's earlier or later. */
        const val NUDGE_SETTLE_MS = 500L
        /** No longer lined up: further behind than this, a stream jumps back to its own place. */
        const val JUMP_BACK_MS = 2_000L
    }
}
