package app.ultraviolet.ui.home

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.ultraviolet.R
import app.ultraviolet.channels.ChannelAvatars
import app.ultraviolet.channels.ChannelDirectory
import app.ultraviolet.channels.ChannelGroup
import app.ultraviolet.channels.ChannelGroups
import app.ultraviolet.channels.FollowedCategories
import app.ultraviolet.channels.LiveSeen
import app.ultraviolet.channels.SavedChannels
import app.ultraviolet.follows.Follows
import app.ultraviolet.session.SessionStore
import app.ultraviolet.stats.WatchSummary
import app.ultraviolet.stats.WatchTime
import app.ultraviolet.streaks.StreakStatus
import app.ultraviolet.streaks.WatchStreaks
import app.ultraviolet.streaks.missedStreamClips
import app.ultraviolet.streaks.readAfterStream
import app.ultraviolet.twitch.helix.getVideos
import app.ultraviolet.ui.video.VideoRoute
import app.ultraviolet.twitch.catching
import app.ultraviolet.twitch.helix.HelixClient
import app.ultraviolet.twitch.helix.getSchedule
import app.ultraviolet.twitch.orElse
import app.ultraviolet.ui.common.NetworkDiagnostics
import app.ultraviolet.ui.common.epochMillis
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.time.LocalDate
import javax.inject.Inject

data class FollowingPageState(
    val feed: FollowingFeed? = null,
    val refreshing: Boolean = false,
    val error: String? = null,
    val loadedAtMs: Long = 0,
    /** Following › Activity; null until first loaded. */
    val activity: List<ActivityItem>? = null,
    val activityLoading: Boolean = false,
    /** Watch streak status per channel ID (Settings › Watch streak › show on Following); see StreakStatus. */
    val streaks: Map<String, StreakStatus> = emptyMap(),
    /** A past broadcast to open, for saving a missed streak; cleared by [FollowingPageViewModel.videoOpened]. */
    val openVideo: VideoRoute? = null,
) {
    /** The channels are there, but not one of their schedules could be read, and nothing is being loaded any more. */
    val activityFailed: Boolean get() = feed != null && activity == null && !refreshing && !activityLoading
}

/** The Following page: live and offline Twitch follows plus channels saved on the phone (guests: saved only). */
@HiltViewModel
class FollowingPageViewModel @Inject constructor(
    private val follows: Follows,
    private val session: SessionStore,
    private val directory: ChannelDirectory,
    private val savedChannels: SavedChannels,
    private val liveSeen: LiveSeen,
    private val helix: HelixClient,
    private val avatars: ChannelAvatars,
    @ApplicationContext private val context: Context,
    mutedChannels: app.ultraviolet.channels.MutedChannels,
    private val streaks: WatchStreaks,
    private val gql: app.ultraviolet.twitch.publicapi.ViewerGql,
    categories: FollowedCategories,
    private val homePrefs: HomePrefs,
    channelGroups: ChannelGroups,
    private val watchTime: WatchTime,
) : ViewModel() {
    private val _state = MutableStateFlow(FollowingPageState())
    /** The page without muted channels (they stay followed on Twitch; MutedChannels). */
    val state: StateFlow<FollowingPageState> = kotlinx.coroutines.flow.combine(_state, mutedChannels.ids) { s, muted ->
        if (muted.isEmpty()) s else s.copy(feed = s.feed?.without(muted), activity = s.activity?.filter { it.channelId !in muted })
    }.stateIn(viewModelScope, kotlinx.coroutines.flow.SharingStarted.Eagerly, FollowingPageState())
    private val _message = MutableStateFlow<String?>(null)
    /** Something to tell once; on its own, as the start screen reads only this and not every change of [state]. */
    val message: StateFlow<String?> = _message.asStateFlow()
    /** Read ahead: a row that joins the list after it has drawn would sit above the screen's top edge, unseen. */
    val followedCategories = categories.list.stateIn(viewModelScope, kotlinx.coroutines.flow.SharingStarted.Eagerly, emptyList())
    // Read ahead too, so the buttons on top don't change once drawn.
    val groups: StateFlow<List<ChannelGroup>> = channelGroups.groups.stateIn(viewModelScope, kotlinx.coroutines.flow.SharingStarted.Eagerly, emptyList())
    val order: StateFlow<FollowingOrder> = homePrefs.followingOrder.stateIn(viewModelScope, kotlinx.coroutines.flow.SharingStarted.Eagerly, FollowingOrder())
    private val _filter = MutableStateFlow(FollowingFilter())
    /** Until the app is closed; the same for all sections. */
    val filter: StateFlow<FollowingFilter> = _filter.asStateFlow()
    private val _watched = MutableStateFlow<Map<String, Long>>(emptyMap())
    /** Login -> seconds watched lately, as of the last load: counted on, the order would change while looking at it. */
    val watched: StateFlow<Map<String, Long>> = _watched.asStateFlow()
    private var job: Job? = null
    private var activityJob: Job? = null
    private var activityAtMs = 0L
    private var streakJob: Job? = null
    /** When Twitch's streak count was last read per channel (one read per [STREAK_READ_EVERY_MS]). */
    private val streakReadAt = mutableMapOf<String, Long>()

    init {
        refresh()
        // Saving or removing a channel (here, on a card or on its channel screen) shows up right away.
        viewModelScope.launch { savedChannels.channels.drop(1).collect { refresh() } }
        // So do follows and unfollows made in the app.
        viewModelScope.launch { follows.changes.drop(1).collect { refresh() } }
        // Turning the streak display on or off, or picking channels, shows at once.
        viewModelScope.launch { streaks.prefs.drop(1).collect { _state.value.feed?.let(::loadStreaks) } }
        // The group being looked at was deleted: all channels again.
        viewModelScope.launch {
            groups.collect { list -> _filter.update { f -> if (f.group != null && list.none { it.id == f.group }) f.copy(group = null) else f } }
        }
        // Sorting by it was just picked, or the log has been read from its file.
        viewModelScope.launch {
            kotlinx.coroutines.flow.combine(order, watchTime.log.map { it != null }.distinctUntilChanged()) { o, _ -> o }.collect(::readWatched)
        }
    }

    fun setOrder(order: FollowingOrder) {
        viewModelScope.launch { homePrefs.setFollowingOrder(order) }
    }

    fun setFilter(change: (FollowingFilter) -> FollowingFilter) = _filter.update(change)

    /** The time per channel, only while something is sorted by it. */
    private fun readWatched(order: FollowingOrder) {
        if (order.live != LiveSort.MostWatched && order.offline != OfflineSort.MostWatched) return
        val log = watchTime.log.value ?: return
        val today = LocalDate.now()
        _watched.value = WatchSummary.of(log, today.minusDays(WATCHED_DAYS - 1), today).channels.associate { it.login.lowercase() to it.seconds }
    }

    /** [force]: also reload the followed-channel list (otherwise cached for 30 minutes). */
    fun refresh(force: Boolean = false) {
        job?.cancel()
        _state.update { it.copy(refreshing = true, error = null) }
        job = viewModelScope.launch {
            try {
                val loggedIn = session.account != null
                // Independent lists: ask for them together.
                val (followedLive, followed) = coroutineScope {
                    val live = async { if (loggedIn) follows.liveStreams(force = true) else emptyList() }
                    val channels = async { if (loggedIn) follows.channels(force) else emptyList() }
                    live.await() to channels.await()
                }
                val saved = savedChannels.current()
                // Saved channels that are also followed and live are known already; ask only about the rest.
                val known = followedLive.map { it.userId }.toSet() + followed.map { it.id }
                val savedLive = directory.liveStreams(saved.map { it.id }.filter { it !in known })
                // Emote pre-loading: followed and saved channels live in the last 7 days.
                runCatching { liveSeen.record((followedLive + savedLive).distinctBy { it.userId }) }
                val lastSeen = runCatching { liveSeen.all().associate { it.id to it.lastLive } }.getOrDefault(emptyMap())
                avatars.remember(followed.associate { it.id to it.avatarUrl })
                val feed = FollowingFeed.merge(followedLive, savedLive, followed, saved, lastSeen)
                readWatched(order.value)
                _state.update { it.copy(feed = feed, loadedAtMs = System.currentTimeMillis()) }
                loadStreaks(feed)
                if (loggedIn && (force || System.currentTimeMillis() - activityAtMs >= ACTIVITY_MAX_AGE_MS)) loadActivity(feed)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update { it.copy(error = NetworkDiagnostics.explain(context, e)) }
            } finally {
                // Cancelled: the next load has started, and "refreshing" is its to clear.
                if (isActive) _state.update { it.copy(refreshing = false) }
            }
        }
    }

    /**
     * Schedules of the followed and saved channels, most recently live first, at most [MAX_SCHEDULES] (one
     * `GET /schedule` each, a few at a time); kept for [ACTIVITY_MAX_AGE_MS].
     */
    private fun loadActivity(feed: FollowingFeed) {
        activityJob?.cancel()
        val ids = (feed.live.map { it.stream.userId } + feed.offline.map { it.id }).distinct().take(MAX_SCHEDULES)
        _state.update { it.copy(activityLoading = true) }
        activityJob = viewModelScope.launch {
            try {
                val read = ids.chunked(PARALLEL).flatMap { chunk ->
                    coroutineScope { chunk.map { id -> async { catching { helix.getSchedule(id) } } }.awaitAll() }
                }
                val now = System.currentTimeMillis()
                // Not all of them answered: that is no "nothing scheduled", so they are read again soon.
                activityAtMs = if (read.any { it.isFailure }) now - ACTIVITY_MAX_AGE_MS + ACTIVITY_RETRY_MS else now
                if (read.isEmpty() || read.any { it.isSuccess }) {
                    _state.update { it.copy(activity = Activity.upcoming(read.mapNotNull { r -> r.getOrNull() }, now)) }
                }
            } finally {
                // Cancelled: the next load has started, and "activityLoading" is its to clear.
                if (isActive) _state.update { it.copy(activityLoading = false) }
            }
        }
    }

    /**
     * The watch streak status of the feed's channels: live ones with a known streak or picked for reminders (their
     * streak session noted, as the reminder check does), and offline ones whose last stream the app saw. With the
     * twitch.tv login, Twitch's own count is read first (at most [MAX_STREAK_READS] channels), which both finds
     * streaks the app didn't know and confirms kept ones.
     */
    private fun loadStreaks(feed: FollowingFeed) {
        streakJob?.cancel()
        streakJob = viewModelScope.launch {
            val prefs = streaks.prefs.first()
            if (!prefs.showOnFeed || session.account == null) {
                _state.update { it.copy(streaks = emptyMap()) }
                return@launch
            }
            val marked = prefs.channels.map { it.id }.toSet()
            val now = System.currentTimeMillis()
            // Live first (where the streak is decided now), then offline ones the app saw live lately.
            val sessions = streaks.sessions(feed.offline.map { it.id }) // one read for all of them
            val offline = feed.offline.filter { c -> sessions[c.id]?.let { now - it.lastSeenMillis < StreakStatus.RECOVERY_MS } == true }
            val liveIds = feed.live.map { it.stream.userId }.toSet()
            val toRead = (liveIds + offline.map { it.id })
                .filter { now - (streakReadAt[it] ?: 0L) >= STREAK_READ_EVERY_MS }
                .take(MAX_STREAK_READS)
            if (gql.hasLogin && toRead.isNotEmpty()) {
                toRead.chunked(PARALLEL).forEach { chunk ->
                    coroutineScope {
                        chunk.map { id ->
                            async {
                                val session = sessions[id]
                                if (id !in liveIds && session != null) {
                                    // Offline after a stream: Twitch tells an intact, a suspended (savable) and a lost streak apart.
                                    if (streaks.readAfterStream(gql, id, session) != null) streakReadAt[id] = System.currentTimeMillis()
                                    return@async
                                }
                                val count = runCatching { gql.watchStreak(id)?.count }.getOrNull() ?: return@async
                                streakReadAt[id] = System.currentTimeMillis()
                                // Live, a 0 is kept only where it says something (a picked channel, or one with a known streak to clear).
                                val zeroMatters = id in marked || streaks.streak(id).first()?.count != null
                                if (count > 0 || zeroMatters) streaks.recordCount(id, count)
                            }
                        }.awaitAll()
                    }
                }
            }
            val result = mutableMapOf<String, StreakStatus>()
            for (e in feed.live) {
                val id = e.stream.userId
                if (id !in marked && (streaks.streak(id).first()?.count ?: 0) <= 0) continue
                streaks.sawLive(id, e.stream.id, epochMillis(e.stream.startedAt) ?: 0L)
                streaks.status(id, live = true, marked = id in marked)?.let { result[id] = it }
            }
            for (c in offline) {
                sessions[c.id]?.let { streaks.sawOffline(c.id, it) } // bounds when that stream's clips were made
                streaks.status(c.id, live = false, marked = c.id in marked)?.let { result[c.id] = it }
            }
            _state.update { it.copy(streaks = result) }
        }
    }

    /**
     * Saving the missed streak in [channelId]: finds the missed stream's past broadcast and opens it (Twitch asks
     * for 5 minutes of it; the player notes when it has played that long, see WatchStreaks.vodWatched). Without
     * one, a clip of that stream, watched to its end (Twitch counts one of its clips too).
     */
    fun saveStreak(channelId: String, login: String, name: String, avatarUrl: String) {
        viewModelScope.launch {
            val session = streaks.session(channelId) ?: return@launch
            val marked = streaks.prefs.first().channels.any { it.id == channelId }
            val status = streaks.status(channelId, live = false, marked = marked)
            val streamId = (status as? StreakStatus.Missed)?.streamId ?: session.streamIds.lastOrNull() ?: return@launch
            val archives = catching { helix.getVideos(channelId, type = "archive", first = 5).data }.orElse { e ->
                _message.value = NetworkDiagnostics.explain(context, e)
                return@launch
            }
            val vod = StreakStatus.pickVod(archives, session.streamIds, session.startMillis)
            if (vod == null) {
                saveWithClips(channelId, streamId, session, login, name, avatarUrl)
                return@launch
            }
            streaks.startSaving(channelId, streamId, vod.id)
            _state.update {
                it.copy(openVideo = VideoRoute(VideoRoute.KIND_VIDEO, vod.id, login, name, vod.title.ifBlank { vod.id }, vod.createdAt, vod.viewCount, avatarUrl))
            }
        }
    }

    /** No past broadcast of the missed [session]: its clips, the first opened (watched to its end, see VideoPlayerViewModel). */
    private suspend fun saveWithClips(channelId: String, streamId: String, session: app.ultraviolet.streaks.StreakSession, login: String, name: String, avatarUrl: String) {
        // Only a clip of that stream counts (see StreakStatus.pickClips).
        val clips = catching { missedStreamClips(helix, channelId, session, streaks.sawOffline(channelId, session)) }.orElse { e ->
            _message.value = NetworkDiagnostics.explain(context, e)
            return
        }
        val first = clips.firstOrNull()
        if (first == null) {
            _message.value = context.getString(R.string.streak_save_no_vod)
            return
        }
        streaks.startSaving(channelId, streamId, app.ultraviolet.streaks.SaveTarget.Clips(clips.map { it.id }).encode())
        _message.value = context.getString(R.string.streak_save_with_clip)
        _state.update {
            it.copy(openVideo = VideoRoute(VideoRoute.KIND_CLIP, first.id, login, name, first.title.ifBlank { first.id }, first.createdAt, first.viewCount, avatarUrl))
        }
    }

    fun videoOpened() = _state.update { it.copy(openVideo = null) }

    /** Reloads only when the list is older than [maxAgeMs] (coming back to the screen); the streaks are looked at again either way. */
    fun refreshIfOlderThan(maxAgeMs: Long) {
        if (System.currentTimeMillis() - _state.value.loadedAtMs >= maxAgeMs && !_state.value.refreshing) refresh()
        else _state.value.feed?.let(::loadStreaks)
    }

    /** Adds the channels named in [text] (names or twitch.tv links) to the saved channels. */
    fun addSaved(text: String) {
        val logins = SavedChannels.parseLogins(text)
        if (logins.isEmpty()) return
        viewModelScope.launch {
            catching {
                val users = directory.users(logins)
                savedChannels.save(users)
                val missing = logins.filterNot { l -> users.any { it.login.equals(l, ignoreCase = true) } }
                if (missing.isNotEmpty()) {
                    _message.value = context.getString(R.string.saved_not_found, missing.joinToString())
                }
            }.orElse { e ->
                _message.value = NetworkDiagnostics.explain(context, e)
            }
        }
    }

    fun messageShown() { _message.value = null }

    private companion object {
        /** "Watched most by you": over the last three months, so it follows what is watched now. */
        const val WATCHED_DAYS = 90L
        const val MAX_SCHEDULES = 40
        const val PARALLEL = 6
        const val ACTIVITY_MAX_AGE_MS = 30 * 60_000L
        /** After some schedules couldn't be read. */
        const val ACTIVITY_RETRY_MS = 2 * 60_000L
        const val MAX_STREAK_READS = 24
        const val STREAK_READ_EVERY_MS = 10 * 60_000L
    }
}
