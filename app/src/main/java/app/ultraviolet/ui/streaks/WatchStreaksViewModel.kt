package app.ultraviolet.ui.streaks

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.ultraviolet.R
import app.ultraviolet.channels.ChannelAvatars
import app.ultraviolet.channels.ChannelDirectory
import app.ultraviolet.streaks.MissedStreamFinder
import app.ultraviolet.streaks.StreakRecord
import app.ultraviolet.streaks.StreakStatus
import app.ultraviolet.streaks.WatchStreaks
import app.ultraviolet.streaks.readAfterStream
import app.ultraviolet.twitch.catching
import app.ultraviolet.twitch.orElse
import app.ultraviolet.twitch.publicapi.ViewerGql
import app.ultraviolet.ui.common.NetworkDiagnostics
import app.ultraviolet.ui.common.epochMillis
import app.ultraviolet.ui.video.VideoRoute
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import javax.inject.Inject

/** The Watch streaks window: every known streak with where it stands now, and what happened to it. */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class WatchStreaksViewModel @Inject constructor(
    private val streaks: WatchStreaks,
    private val directory: ChannelDirectory,
    private val gql: ViewerGql,
    private val pictures: ChannelAvatars,
    private val missedStreams: MissedStreamFinder,
    @ApplicationContext private val context: Context,
) : ViewModel() {
    /** The channels live now; null until Twitch said so. */
    private val live = MutableStateFlow<Set<String>?>(null)

    /** Time-based states (a missed stream's deadline) move on while the window is open. */
    private val minutes = flow {
        while (true) {
            emit(Unit)
            delay(60_000)
        }
    }

    /** Null until read. */
    val records: StateFlow<List<StreakRecord>?> = combine(live, minutes) { ids, _ -> ids }
        .flatMapLatest { streaks.records(it) }
        .flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    val liveIds: StateFlow<Set<String>?> = live.asStateFlow()
    val avatars: StateFlow<Map<String, String>> = pictures.urls

    private val _refreshing = MutableStateFlow(false)
    val refreshing: StateFlow<Boolean> = _refreshing.asStateFlow()

    /** Why the last refresh or save didn't work, or what to do with the clip that opens. */
    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message.asStateFlow()

    private val _openVideo = MutableStateFlow<VideoRoute?>(null)
    /** What to watch to save a missed streak; cleared by [videoOpened]. */
    val openVideo: StateFlow<VideoRoute?> = _openVideo.asStateFlow()

    /** Twitch tells streaks only to its own login. */
    val hasTwitchLogin: Boolean get() = gql.hasLogin

    private var job: Job? = null

    /** Who is live, the channels' names and Twitch's counts; [force]: also the counts read a moment ago. */
    fun refresh(force: Boolean = false) {
        if (job?.isActive == true) return
        job = viewModelScope.launch {
            _refreshing.value = true
            _message.value = null
            try {
                catching { load(force) }.orElse { _message.value = NetworkDiagnostics.explain(context, it) }
            } finally {
                if (isActive) _refreshing.value = false
            }
        }
    }

    private suspend fun load(force: Boolean) {
        val known = streaks.records(null).first()
        val ids = known.map { it.channelId }
        val streams = directory.liveStreams(ids)
        val now = System.currentTimeMillis()
        val marked = streaks.prefs.first().channels.map { it.id }.toSet()
        val counted = known.filter { it.count != null }.map { it.channelId }.toSet()
        // As the Following page does: the stream a status is about has to be noted first.
        streams.filter { it.userId in counted || it.userId in marked }
            .forEach { streaks.sawLive(it.userId, it.id, epochMillis(it.startedAt) ?: 0L) }
        val liveNow = streams.map { it.userId }.toSet()
        val sessions = streaks.sessions(ids).filter { (id, session) -> id !in liveNow && now - session.lastSeenMillis < StreakStatus.RECOVERY_MS }
        sessions.forEach { (id, session) -> streaks.sawOffline(id, session) }
        live.value = liveNow
        // Only the pictures and newer names are missing without it.
        catching { directory.usersById(ids) }.onSuccess { users ->
            pictures.remember(users.associate { it.id to it.profileImageUrl })
            val names = known.associate { it.channelId to (it.login to it.name) }
            streaks.rememberNames(users.associate { it.id to (it.login to it.displayName) }.filter { (id, name) -> names[id] != name })
        }
        if (!gql.hasLogin) return
        // Those whose streak is being decided first, then the ones Twitch was asked about longest ago.
        val maxAge = if (force) READ_AGAIN_FORCED_MS else READ_AGAIN_MS
        known.filter { now - (it.readAtMillis ?: 0L) >= maxAge }
            .sortedWith(compareBy({ it.channelId !in liveNow && it.channelId !in sessions }, { it.count == null }, { it.readAtMillis ?: 0L }))
            .take(MAX_READS)
            .chunked(PARALLEL)
            .forEach { chunk ->
                coroutineScope { chunk.map { r -> async { catching { read(r.channelId, r.channelId in liveNow, sessions[r.channelId]) } } }.awaitAll() }
            }
    }

    /** Twitch's count for one channel. Its plain answer leaves out a suspended streak, which would read as none. */
    private suspend fun read(id: String, live: Boolean, session: app.ultraviolet.streaks.StreakSession?) {
        if (!live && session != null) {
            streaks.readAfterStream(gql, id, session)
            return
        }
        var count = gql.watchStreak(id)?.count ?: return
        if (count == 0) count = gql.watchStreak(id, includeSuspended = true)?.count ?: return
        streaks.recordCount(id, count)
    }

    fun save(r: StreakRecord) {
        val login = r.login ?: return
        viewModelScope.launch {
            when (val found = missedStreams.find(r.channelId, login, r.name ?: login, avatars.value[r.channelId].orEmpty())) {
                is MissedStreamFinder.Result.Watch -> {
                    if (found.clip) android.widget.Toast.makeText(context, R.string.streak_save_with_clip, android.widget.Toast.LENGTH_LONG).show()
                    _openVideo.value = found.route
                }
                MissedStreamFinder.Result.Nothing -> _message.value = context.getString(R.string.streak_save_no_vod)
                is MissedStreamFinder.Result.Failed -> _message.value = NetworkDiagnostics.explain(context, found.error)
                null -> Unit
            }
        }
    }

    fun videoOpened() {
        _openVideo.value = null
    }

    fun clearHistory() = viewModelScope.launch { streaks.clearHistory() }

    private companion object {
        const val PARALLEL = 6
        const val MAX_READS = 60
        const val READ_AGAIN_MS = 10 * 60_000L
        const val READ_AGAIN_FORCED_MS = 60_000L
    }
}
