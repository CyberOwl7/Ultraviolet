package app.ultraviolet.ui.catchup

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.ultraviolet.background.screenScope
import app.ultraviolet.channels.LiveSeen
import app.ultraviolet.channels.MutedChannels
import app.ultraviolet.channels.SavedChannels
import app.ultraviolet.clips.CatchUp
import app.ultraviolet.clips.CatchUpChannel
import app.ultraviolet.clips.CatchUpStore
import app.ultraviolet.clips.ChannelClips
import app.ultraviolet.debug.DebugLog
import app.ultraviolet.follows.Follows
import app.ultraviolet.stats.WatchSummary
import app.ultraviolet.stats.WatchTime
import app.ultraviolet.twitch.catching
import app.ultraviolet.twitch.helix.Clip
import app.ultraviolet.twitch.helix.HelixClient
import app.ultraviolet.twitch.helix.getChannelClips
import app.ultraviolet.ui.common.NetworkDiagnostics
import app.ultraviolet.ui.video.ClipQueue
import app.ultraviolet.ui.video.QueuedClip
import app.ultraviolet.ui.video.VideoRoute
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import javax.inject.Inject
import kotlin.math.roundToInt

data class CatchUpState(
    val loading: Boolean = true,
    val channels: List<ChannelClips> = emptyList(),
    /** Channels not looked at yet (see [CatchUpViewModel.more]). */
    val left: Int = 0,
    /** Why nothing could be read. */
    val error: String? = null,
    /** Some of the channels couldn't be read. */
    val incomplete: Boolean = false,
    /** The user just said they are caught up: what counted before, to take it back. */
    val undo: Long? = null,
) {
    val clips: List<Clip> get() = channels.flatMap { it.clips }
}

/**
 * The best clips of the user's channels (followed and saved, without the muted ones) from since they last watched
 * each. Read from Twitch when the page is opened, [BATCH] channels at a time, nothing ahead or in the background.
 */
@HiltViewModel
class CatchUpViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val follows: Follows,
    private val savedChannels: SavedChannels,
    private val mutedChannels: MutedChannels,
    private val liveSeen: LiveSeen,
    private val watchTime: WatchTime,
    private val store: CatchUpStore,
    private val helix: HelixClient,
    private val queue: ClipQueue,
) : ViewModel(screenScope()) {
    private val _state = MutableStateFlow(CatchUpState())
    val state: StateFlow<CatchUpState> = _state.asStateFlow()

    /** Clips played, also while the page is open: they stay on it, marked. */
    val seen: StateFlow<Set<String>> = store.seen.stateIn(viewModelScope, SharingStarted.Eagerly, emptySet())

    private var waiting: List<CatchUpChannel> = emptyList()
    private var job: Job? = null

    init {
        refresh()
    }

    fun refresh() = run(fresh = true)

    /** The next [BATCH] channels. */
    fun more() = run(fresh = false)

    private fun run(fresh: Boolean) {
        job?.cancel()
        _state.update { if (fresh) CatchUpState() else it.copy(loading = true, error = null) }
        job = viewModelScope.launch {
            try {
                if (fresh) waiting = CatchUp.channels(known(), System.currentTimeMillis(), store.caughtUpAt())
                read()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                DebugLog.warn(TAG, "Catch up not read (${e.javaClass.simpleName})")
                _state.update { it.copy(error = NetworkDiagnostics.explain(context, e)) }
            } finally {
                // Cancelled: the next load has started, and "loading" is its to clear.
                if (isActive) _state.update { it.copy(loading = false) }
            }
        }
    }

    private suspend fun known(): List<CatchUp.Known> {
        val hidden = mutedChannels.current()
        val watched = store.watched()
        val live = liveSeen.all().associate { it.id to it.lastLive }
        val today = LocalDate.now()
        val seconds = watchTime.log.value?.let { log -> WatchSummary.of(log, today.minusDays(RANK_DAYS - 1), today).channels.associate { it.login.lowercase() to it.seconds } }.orEmpty()
        fun known(id: String, login: String, name: String, avatar: String) =
            CatchUp.Known(id, login, name, avatar, watched[login.lowercase()], live[id] ?: 0L, seconds[login.lowercase()] ?: 0L)
        return (follows.channels().map { known(it.id, it.login, it.displayName, it.avatarUrl) } + savedChannels.current().map { known(it.id, it.login, it.displayName, it.avatarUrl) })
            .distinctBy { it.id }
            .filter { it.id !in hidden }
    }

    /** Asks about the next channels, a few at a time, and shows each lot as it comes. */
    private suspend fun read() {
        val seen = store.seen.first()
        val batch = waiting.take(BATCH)
        var failed = 0
        var problem: Exception? = null
        batch.chunked(PARALLEL).forEach { chunk ->
            val found = coroutineScope {
                chunk.map { c ->
                    async {
                        val since = Instant.ofEpochMilli(c.since).truncatedTo(ChronoUnit.SECONDS).toString()
                        catching { ChannelClips(c, CatchUp.pick(helix.getChannelClips(c.id, startedAt = since).data, c.since, System.currentTimeMillis(), seen)) }
                    }
                }.awaitAll()
            }
            found.forEach { r -> (r.exceptionOrNull() as? Exception)?.let { failed++; problem = it } }
            waiting = waiting.drop(chunk.size)
            _state.update { s ->
                s.copy(channels = s.channels + found.mapNotNull { r -> r.getOrNull()?.takeIf { it.clips.isNotEmpty() } }, left = waiting.size, incomplete = s.incomplete || failed > 0)
            }
        }
        DebugLog.log(TAG, "Catch up: ${batch.size} channels read, $failed failed, ${_state.value.clips.size} clips")
        // Not one of them: that is no "nothing missed".
        problem?.takeIf { failed == batch.size }?.let {
            waiting = batch + waiting
            _state.update { s -> s.copy(left = waiting.size, incomplete = false) }
            throw it
        }
    }

    /** All clips one after another, from [clipId] (null: the first not seen yet); the route to open the player with. */
    fun play(clipId: String?): VideoRoute? {
        val clips = _state.value.channels.flatMap { (c, clips) ->
            clips.map {
                QueuedClip(
                    VideoRoute(VideoRoute.KIND_CLIP, it.id, c.login, c.name, it.title.ifBlank { it.id }, it.createdAt, it.viewCount, c.avatarUrl),
                    it.thumbnailUrl, it.duration.roundToInt(),
                )
            }
        }
        if (clips.isEmpty()) return null
        val from = clips.indexOfFirst { if (clipId != null) it.route.id == clipId else it.route.id !in seen.value }
        return queue.put(clips, from.coerceAtLeast(0))
    }

    /** "I'm caught up": from now on only what is clipped after this. */
    fun caughtUp() {
        viewModelScope.launch {
            val before = store.caughtUpAt()
            store.setCaughtUpAt(System.currentTimeMillis())
            job?.cancel()
            waiting = emptyList()
            _state.value = CatchUpState(loading = false, undo = before)
        }
    }

    fun undoCaughtUp() {
        val before = _state.value.undo ?: return
        viewModelScope.launch {
            store.setCaughtUpAt(before)
            refresh()
        }
    }

    private companion object {
        const val TAG = "clips"
        const val BATCH = 30
        const val PARALLEL = 6
        const val RANK_DAYS = 90L
    }
}
