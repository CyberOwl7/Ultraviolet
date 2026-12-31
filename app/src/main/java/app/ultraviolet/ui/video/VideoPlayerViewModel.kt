package app.ultraviolet.ui.video

import android.content.Context
import androidx.annotation.OptIn
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.navigation.toRoute
import app.ultraviolet.background.screenScope
import app.ultraviolet.debug.DebugLog
import app.ultraviolet.playback.PlaylistFilteringDataSource
import app.ultraviolet.playback.VideoPositions
import app.ultraviolet.settings.DataSaver
import app.ultraviolet.settings.DataSaverBlocked
import app.ultraviolet.settings.DataSaverDecision
import app.ultraviolet.twitch.catching
import app.ultraviolet.twitch.orElse
import app.ultraviolet.twitch.playback.ClipPlayback
import app.ultraviolet.twitch.playback.MutedPart
import app.ultraviolet.twitch.playback.VideoPlayback
import app.ultraviolet.twitch.playback.VideoPlaybackException
import app.ultraviolet.twitch.playback.VideoPlaybackResolver
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable

/**
 * A channel's video (past broadcast, highlight, upload: [kind] "video") or clip ([kind] "clip", [id] its slug), with
 * what the list already knew about it, so the screen has its title and channel at once.
 */
@Serializable
data class VideoRoute(
    val kind: String,
    val id: String,
    /** The channel's login (its page, chat replay); empty when unknown. */
    val login: String,
    val channelName: String,
    val title: String,
    /** RFC 3339. */
    val createdAt: String = "",
    val views: Int = 0,
    val avatarUrl: String = "",
    /** Where to start, in seconds (a video link's `?t=`); 0 for where it was left. */
    val startSeconds: Int = 0,
) {
    val isClip: Boolean get() = kind == KIND_CLIP

    companion object {
        const val KIND_VIDEO = "video"
        const val KIND_CLIP = "clip"
    }
}

/** Why the video can't play. */
enum class VideoProblem { NotFound, SubscribersOnly, Integrity, Failed, DataSaver }

data class VideoUiState(
    val loading: Boolean = true,
    val problem: VideoProblem? = null,
    /** A clip's files (it has no HLS qualities: another quality is another file). */
    val clipQualities: List<ClipPlayback.Quality> = emptyList(),
    val clipQuality: Int = 0,
    val speed: Float = 1f,
)

/**
 * Plays one channel video or clip in a player of its own (not the live stream's service: none of the live-only
 * work applies, and the live stream is stopped when a video opens). Videos resume where they were left
 * ([VideoPositions]); the player goes when the screen does.
 */
@OptIn(UnstableApi::class)
@HiltViewModel
class VideoPlayerViewModel @Inject constructor(
    @ApplicationContext context: Context,
    savedState: SavedStateHandle,
    private val resolver: VideoPlaybackResolver,
    private val positions: VideoPositions,
    private val gql: app.ultraviolet.twitch.publicapi.ViewerGql,
    roomEmotes: app.ultraviolet.twitch.emotes.RoomEmotes,
    directory: app.ultraviolet.channels.ChannelDirectory,
    private val chatDisplay: app.ultraviolet.chat.ChatDisplaySettings,
    private val playbackSettings: app.ultraviolet.settings.PlaybackSettings,
    private val streaks: app.ultraviolet.streaks.WatchStreaks,
    private val replayReporter: app.ultraviolet.streaks.ReplayReporter,
    private val continueWatching: app.ultraviolet.playback.ContinueWatching,
    private val downloads: app.ultraviolet.downloads.VideoDownloads,
    private val restoredSound: app.ultraviolet.playback.RestoredSound,
    private val settings: app.ultraviolet.settings.SettingsStore,
    private val channelPlayback: app.ultraviolet.channels.ChannelPlayback,
    private val clipQueue: ClipQueue,
    private val dataSaver: DataSaver,
) : ViewModel(screenScope()) {
    /** What plays: what the screen was opened with, or with a [queue] the clip that is on. */
    var route = savedState.toRoute<VideoRoute>()
        private set

    private val _queue = MutableStateFlow(if (route.isClip) clipQueue.take(route.id) else null)
    /** The clips that play one after another (catching up); null: just this video or clip. */
    val queue: StateFlow<ClipQueueState?> = _queue.asStateFlow()
    /** The next clip's files, looked up while the one before it plays. */
    private var ahead: Pair<String, Deferred<ClipPlayback>>? = null
    /** The quality picked in the gear (its name), for the clips after it too. */
    private var clipQualityName: String? = null
    private var loading: Job? = null

    /** The video as its own files, while it plays from those instead of playlists with ads in them ([findVideo]). */
    @Volatile private var ownFiles: VideoPlayback? = null

    /** The parts Twitch muted, by when they are on, as the playlist that was read last has them. */
    @Volatile private var mutedParts: List<Pair<LongRange, MutedPart>> = emptyList()

    /** How loud it plays when not muted, over 100% too. */
    val level = app.ultraviolet.playback.StreamLevel()

    val player: ExoPlayer = ExoPlayer.Builder(context)
        .setRenderersFactory(app.ultraviolet.playback.SyncedRenderersFactory(context, level = level, live = false))
        // Downloaded segments come from the phone (downloads/VideoDownloads), the rest from the network.
        .setMediaSourceFactory(DefaultMediaSourceFactory(PlaylistFilteringDataSource.Factory(downloads.playbackDataSource(), ::onPlaylist)))
        .setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(), true)
        .setHandleAudioBecomingNoisy(true)
        .setSeekBackIncrementMs(SKIP_MS)
        .setSeekForwardIncrementMs(SKIP_MS)
        .build()

    private val _state = MutableStateFlow(VideoUiState())
    val state: StateFlow<VideoUiState> = _state.asStateFlow()

    /** What Settings › Data saver asks for now. */
    private var saver = DataSaverDecision.NONE
    /** All of the video is on the phone: playing it costs no data. */
    private var saved = false

    private var saving: Job? = null
    /** How long this video has played here, for saving a missed watch streak with it (WatchStreaks.vodWatched). */
    private var playedMs = 0L
    /** The missed streak's save this clip is part of (WatchStreaks.saveTargetFor); null: none, or a video. */
    private var clipSave: String? = null
    private var clipWatch: Job? = null
    /** The clip's number at Twitch, for [reportSave]. */
    private var clipNumber: String? = null
    private var saveReports: Job? = null
    private val clipLookups = kotlinx.coroutines.CoroutineScope(viewModelScope.coroutineContext + kotlinx.coroutines.SupervisorJob(viewModelScope.coroutineContext[Job]))

    /** What the screen shows about it: the route's, or looked up when it came from a link (only its ID known). */
    private val _info = MutableStateFlow(route)
    val info: StateFlow<VideoRoute> = _info.asStateFlow()
    private val details: Deferred<VideoRoute> = viewModelScope.async { if (route.title.isNotBlank()) route else lookUp() }

    init { followVolume() }

    /** The channel's volume as on its live streams; with a [queue] the next clip's channel may have another. */
    private fun followVolume() {
        val playing = route
        viewModelScope.launch {
            val others = playbackSettings.prefs.first().volume
            val memory = channelPlayback.saved.first()
            if (route.id != playing.id) return@launch // the clip after it has asked for its own
            level.follow(player, memory.volume(playing.login) ?: others)
            // Opened from a link: whose video it is comes later. By then the slider may have been moved.
            if (playing.login.isBlank()) {
                val found = memory.volume(details.await().login) ?: return@launch
                if (route.id == playing.id && level.level.value == others) level.follow(player, found)
            }
        }
    }

    /** Saved for the channel when the slider is let go (VolumeControl). */
    fun saveVolume(volume: Float) {
        val login = route.login
        viewModelScope.launch { channelPlayback.chooseVolume(login.ifBlank { details.await().login }, volume, playbackSettings) }
    }

    /** A video's chat replay (clips have none here); started once the video plays. */
    val replay: ChatReplayController? = if (route.isClip) null else ChatReplayController(
        viewModelScope, gql, roomEmotes, directory, route.id, login = { details.await().login }, position = { player.currentPosition },
    )

    /** How chat looks (Settings › Chat), for the replay. */
    val chatPrefs: StateFlow<app.ultraviolet.chat.ChatDisplayPrefs> =
        chatDisplay.prefs.stateIn(viewModelScope, SharingStarted.Eagerly, app.ultraviolet.chat.ChatDisplayPrefs())

    /** The replay's text pinched to another size (Settings › Chat has it too). */
    fun setTextScale(scale: Float) {
        viewModelScope.launch { chatDisplay.setTextScale(scale) }
    }

    init {
        player.addListener(object : Player.Listener {
            override fun onPlayerError(error: PlaybackException) {
                DebugLog.warn("video", "Video ${route.id} stopped: ${error.errorCodeName}")
                // A sub-only video's segments answer 403 when the playlist was allowed (e.g. a quality it restricts).
                val forbidden = (error.cause as? androidx.media3.datasource.HttpDataSource.InvalidResponseCodeException)?.responseCode == 403
                _state.update { it.copy(problem = if (forbidden) VideoProblem.SubscribersOnly else VideoProblem.Failed) }
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                if (!isPlaying) savePosition()
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_ENDED && _queue.value != null) clipEnded()
            }
        })
        load()
        viewModelScope.launch {
            dataSaver.decisions.collect {
                saver = it
                followDataSaver()
            }
        }
    }

    private val stoppedForData: Boolean get() = _state.value.problem == VideoProblem.DataSaver

    /** On mobile data, as for live streams: stopped, sound only, or kept under a bitrate. */
    private fun followDataSaver() {
        val asked = if (saved) DataSaverDecision.NONE else saver
        val now = player.trackSelectionParameters
        val cap = asked.maxVideoBitrate ?: Int.MAX_VALUE
        if (now.maxVideoBitrate != cap || (C.TRACK_TYPE_VIDEO in now.disabledTrackTypes) != asked.audioOnly) {
            player.trackSelectionParameters = now.buildUpon()
                .setMaxVideoBitrate(cap)
                .setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, asked.audioOnly)
                // A quality picked on Wi-Fi would go on over the cap.
                .apply { if (cap < now.maxVideoBitrate) clearOverrides() }
                .build()
        }
        if (asked.stopStreams) {
            if (stoppedForData || player.mediaItemCount == 0) return // (one still being looked up: see load)
            DebugLog.log("video", "Data saver: video stopped on a metered network")
            player.stop()
            _state.update { it.copy(problem = VideoProblem.DataSaver) }
        } else if (stoppedForData && dataSaver.mayResume()) {
            resumeAfterDataSaver()
        }
    }

    private fun resumeAfterDataSaver() {
        if (player.mediaItemCount == 0) return load()
        _state.update { it.copy(problem = null) }
        player.prepare() // where it was, paused if it was paused
    }

    /** "Play anyway": the data saver steps aside until the next unmetered network. */
    fun playAnyway() {
        dataSaver.allowForNow()
        saver = DataSaverDecision.NONE
        if (stoppedForData) resumeAfterDataSaver()
    }

    /** Finds the video's playlist (or the clip's files) and starts playing, where it was left for a video. */
    fun load() {
        _state.update { it.copy(loading = true, problem = null) }
        loading?.cancel()
        loading = viewModelScope.launch {
            saved = !route.isClip && downloads.isComplete(route.id)
            followDataSaver()
            val item = catching {
                if (route.isClip) {
                    // Opened to save a missed streak: watched to its end, that saves it (see watchClipForSave).
                    clipSave = streaks.saveTargetFor(route.id)
                    val clip = clipFiles(route.id)
                    clipNumber = clip.id
                    val quality = clip.qualities.indexOfFirst { it.label == clipQualityName }.coerceAtLeast(0)
                    _state.update { it.copy(clipQualities = clip.qualities, clipQuality = quality) }
                    MediaItem.Builder().setUri(clip.qualities[quality].url).setMimeType(MimeTypes.VIDEO_MP4).build()
                } else {
                    // Saved on the phone: its own playlist and quality, playable without a network.
                    downloads.request(route.id)?.toMediaItem()
                        ?: MediaItem.Builder().setUri(findVideo().url).setMimeType(MimeTypes.APPLICATION_M3U8).build()
                }
            }.getOrElse { e ->
                // The class only: the message can carry a URL or the server's own text.
                DebugLog.warn("video", "Video ${route.id} not playable: ${e.javaClass.simpleName}")
                // Deleted since the list was read: on to the one after it.
                if (e is VideoPlaybackException.NotFound && _queue.value?.hasNext == true) {
                    clipQueue.seen(route.id)
                    playClip(_queue.value!!.index + 1)
                    return@launch
                }
                val problem = when (e) {
                    is DataSaverBlocked -> VideoProblem.DataSaver
                    is VideoPlaybackException.NotFound -> VideoProblem.NotFound
                    is VideoPlaybackException.SubscribersOnly -> VideoProblem.SubscribersOnly
                    is VideoPlaybackException.IntegrityRequired -> VideoProblem.Integrity
                    else -> VideoProblem.Failed
                }
                _state.update { it.copy(loading = false, problem = problem) }
                return@launch
            }
            val at = when {
                player.currentMediaItem != null -> player.currentPosition // Try again
                route.isClip -> 0L
                route.startSeconds > 0 -> route.startSeconds * 1000L // a link's start time
                else -> positions.get(route.id) ?: 0L // where it was left
            }
            player.setMediaItem(item, at)
            val held = saver.stopStreams && !saved
            if (!held) player.prepare()
            player.playWhenReady = true
            _state.update { it.copy(loading = false, problem = if (held) VideoProblem.DataSaver else null) }
            keepSaving()
            watchClipForSave()
            reportSave()
            replay?.start()
            findNextClip()
        }
    }

    /** Plays the clip at [index] of the [queue], from its start. */
    fun playClip(index: Int) {
        val queue = _queue.value ?: return
        val clip = queue.clips.getOrNull(index) ?: return
        if (index != queue.index) noteSeen() // skipped when it was mostly over
        clipWatch?.cancel()
        saveReports?.cancel()
        player.stop()
        player.clearMediaItems()
        route = clip.route
        _info.value = clip.route
        _queue.value = queue.copy(index = index)
        followVolume()
        load()
    }

    private suspend fun clipFiles(id: String): ClipPlayback {
        val early = ahead?.takeIf { it.first == id }?.second
        // (The early look failed: asked again now.)
        return early?.let { catching { it.await() }.getOrNull() } ?: resolver.clip(id)
    }

    private fun findNextClip() {
        val queue = _queue.value ?: return
        val next = queue.clips.getOrNull(queue.index + 1)?.route?.id ?: return
        if (ahead?.first == next) return
        ahead?.second?.cancel()
        // (Supervised: one that fails is the next clip's trouble, not this one's.)
        ahead = next to clipLookups.async { resolver.clip(next) }
    }

    private fun clipEnded() {
        clipQueue.seen(route.id)
        val ended = route.id
        viewModelScope.launch {
            // A streak saved with this clip reads the player's end first (watchClipForSave).
            if (clipSave != null) delay(2 * CLIP_TICK_MS)
            val queue = _queue.value ?: return@launch
            if (route.id == ended && queue.hasNext && player.playbackState == Player.STATE_ENDED) playClip(queue.index + 1)
        }
    }

    /** Leaving a clip of the [queue]: seen when at least half of it had played. */
    private fun noteSeen() {
        if (_queue.value == null) return
        val length = player.duration.takeIf { it != C.TIME_UNSET && it > 0 } ?: return
        if (player.currentPosition >= length / 2) clipQueue.seen(route.id)
    }

    /** The video's playlist. With ads blocked, and Twitch having built ads into it, those are left out of it ([ownFiles]). */
    private suspend fun findVideo(): VideoPlayback {
        val found = resolver.video(route.id)
        ownFiles = if (!found.hasAds || !blocksAds()) null else catching {
            withTimeoutOrNull(OWN_FILES_WAIT_MS) { resolver.withoutAds(route.id, found) }
        }.orElse { null }
        if (found.hasAds) DebugLog.log("video", "Video ${route.id} has ads built in; ${if (ownFiles != null) "playing its own files instead" else "played as it is"}")
        return found
    }

    /** Settings › Block ads, and the channel isn't in Support mode. */
    private suspend fun blocksAds(): Boolean {
        if (!settings.blockAds.first()) return false
        val login = details.await().login
        return settings.supportedChannels.first().values.none { it.equals(login, ignoreCase = true) }
    }

    /** What the player reads for the playlist at [url] (its loading threads). */
    private fun onPlaylist(url: String, playlist: String): String {
        ownFiles?.let { if (url == it.url) return it.masterPlaylist }
        if ("#EXTINF" in playlist) mutedParts = MutedPart.listed(playlist, url)
        return playlist
    }

    /** Whether what plays at [position] is a part Twitch muted, and its sound couldn't be had. */
    fun isMutedAt(position: Long): Boolean =
        mutedParts.any { (time, part) -> position in time && restoredSound.isSilent(part) }

    /** The title, channel and counts of a video or clip opened from a link; the route as it is when they can't be had. */
    private suspend fun lookUp(): VideoRoute {
        val d = catching { gql.videoDetails(route.id, clip = route.isClip) }.getOrNull()
        if (d == null) {
            DebugLog.warn("video", "No details for ${route.id}")
            return route
        }
        return route.copy(
            login = d.login.ifBlank { route.login }, channelName = d.displayName, title = d.title,
            createdAt = d.createdAt, views = d.views, avatarUrl = d.avatarUrl,
        ).also { _info.value = it }
    }

    /** Another of the clip's files, from where it is now. */
    fun setClipQuality(index: Int) {
        val q = _state.value.clipQualities.getOrNull(index) ?: return
        val at = player.currentPosition
        val playing = player.playWhenReady
        player.setMediaItem(MediaItem.Builder().setUri(q.url).setMimeType(MimeTypes.VIDEO_MP4).build(), at)
        if (!stoppedForData) player.prepare()
        player.playWhenReady = playing
        clipQualityName = q.label
        _state.update { it.copy(clipQuality = index) }
    }

    /** This video's download (downloads/VideoDownloads), for the gear menu; null when there's none. */
    val download: StateFlow<app.ultraviolet.downloads.VideoDownloads.Item?> =
        downloads.items.map { list -> list.firstOrNull { it.route.id == route.id } }.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    /** Saves this video on the phone in the best quality up to [maxHeight]; [done] gets a problem's text, or null. */
    fun download(maxHeight: Int, done: (Throwable?) -> Unit) {
        viewModelScope.launch { done(downloads.start(_info.value, maxHeight)) }
    }

    fun removeDownload() = downloads.remove(route.id)

    fun setSpeed(speed: Float) {
        player.setPlaybackSpeed(speed)
        _state.update { it.copy(speed = speed) }
    }

    /** Saves where a video is every few seconds while it plays (a crash or a closed app loses little). */
    private fun keepSaving() {
        if (route.isClip) return
        saving?.cancel()
        saving = viewModelScope.launch {
            while (isActive) {
                delay(SAVE_EVERY_MS)
                if (player.isPlaying) {
                    savePosition()
                    val before = playedMs
                    playedMs += SAVE_EVERY_MS
                    if (before < app.ultraviolet.streaks.StreakStatus.SAVE_WATCH_MS && playedMs >= app.ultraviolet.streaks.StreakStatus.SAVE_WATCH_MS &&
                        streaks.vodWatched(route.id)
                    ) {
                        DebugLog.log("streaks", "Past broadcast ${route.id} watched long enough to save the missed streak")
                    }
                }
            }
        }
    }

    /**
     * A clip opened to save a missed streak ([clipSave]): once it has played to its end (time it actually played,
     * not skipped through), the save counts as watched; one whole clip of the stream is taken to be enough.
     */
    private fun watchClipForSave() {
        val save = clipSave ?: return
        clipWatch?.cancel()
        clipWatch = viewModelScope.launch {
            var played = 0L
            while (isActive) {
                delay(CLIP_TICK_MS)
                // The clip's time that played (faster or slower than the clock at another speed).
                if (player.isPlaying) played += (CLIP_TICK_MS * player.playbackParameters.speed).toLong()
                if (player.playbackState != Player.STATE_ENDED) continue
                if (app.ultraviolet.streaks.StreakStatus.clipWatched(played, player.duration) && streaks.vodWatched(save)) {
                    DebugLog.log("streaks", "Clip ${route.id} watched to its end: the missed streak's save counts")
                    return@launch
                }
                played = 0L // ended after a skip: counts again from a replay
            }
        }
    }

    /** Opened to save a missed streak: Twitch is told that it is watched, as by its own player. */
    private fun reportSave() {
        val playing = route
        val video = if (playing.isClip) clipNumber else playing.id
        saveReports?.cancel()
        saveReports = viewModelScope.launch {
            if (streaks.saveTargetFor(playing.id) == null) return@launch
            catching { replayReporter.report(playing.login.ifBlank { details.await().login }, video, playing.id.takeIf { playing.isClip }, player) }
        }
    }

    private fun savePosition() {
        if (route.isClip || player.currentMediaItem == null) return
        val duration = player.duration.takeIf { it != C.TIME_UNSET } ?: 0L
        val at = player.currentPosition
        val keep = positions.save(route.id, at, duration)
        // The start screen's "Continue watching" row, with the title and channel as known by now.
        continueWatching.update(_info.value, at, duration, keep)
    }

    override fun onCleared() {
        savePosition()
        noteSeen()
        player.release()
    }

    private companion object {
        const val SKIP_MS = 10_000L
        const val SAVE_EVERY_MS = 10_000L
        private const val CLIP_TICK_MS = 500L
        /** How long a video with ads built in may take to find its own files before it plays as Twitch sent it. */
        const val OWN_FILES_WAIT_MS = 5_000L
    }
}
