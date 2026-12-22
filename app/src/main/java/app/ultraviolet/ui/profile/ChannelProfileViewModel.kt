package app.ultraviolet.ui.profile

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.navigation.toRoute
import app.ultraviolet.debug.DebugLog
import app.ultraviolet.session.SessionStore
import app.ultraviolet.twitch.catching
import app.ultraviolet.twitch.helix.ChannelSchedule
import app.ultraviolet.twitch.helix.Clip
import app.ultraviolet.twitch.helix.HelixClient
import app.ultraviolet.twitch.helix.HelixPage
import app.ultraviolet.twitch.helix.Stream
import app.ultraviolet.twitch.helix.User
import app.ultraviolet.twitch.helix.Video
import app.ultraviolet.twitch.helix.getChannelClips
import app.ultraviolet.twitch.helix.getSchedule
import app.ultraviolet.twitch.helix.getVideos
import app.ultraviolet.twitch.publicapi.ChannelProfile
import app.ultraviolet.twitch.publicapi.ViewerGql
import dagger.hilt.android.lifecycle.HiltViewModel
import java.time.Instant
import java.time.temporal.ChronoUnit
import javax.inject.Inject
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable

/** A channel's page in the app (ChannelProfileScreen). */
@Serializable data class ChannelProfileRoute(val login: String)

/** The page's header and About tab. */
data class ProfileUi(
    val login: String,
    /** Twitch's API user (follow, go-live bell and the channel menu go by it). */
    val user: User? = null,
    /** The website's view of the channel: banner, followers, panels... (null until read, or when it couldn't be). */
    val profile: ChannelProfile? = null,
    /** The stream, when live (its tags show under the header). */
    val stream: Stream? = null,
    val loading: Boolean = true,
    val notFound: Boolean = false,
    /** Nothing could be read (network, Twitch). */
    val failed: Boolean = false,
    val schedule: ChannelSchedule? = null,
) {
    val displayName: String get() = profile?.displayName?.ifEmpty { null } ?: user?.displayName ?: login
    val live: Boolean get() = stream != null || profile?.live != null
    /** The channel's picture ("" when unknown). */
    val avatarUrl: String get() = profile?.profileImageUrl ?: user?.profileImageUrl.orEmpty()
}

/** A list read a page at a time. */
data class Paged<T>(
    val items: List<T> = emptyList(),
    val cursor: String? = null,
    val loading: Boolean = false,
    /** Read at least once (an empty list then means there is none). */
    val loaded: Boolean = false,
    val failed: Boolean = false,
) {
    val more: Boolean get() = cursor != null
}

enum class VideoFilter(val type: String) { All("all"), Broadcasts("archive"), Highlights("highlight"), Uploads("upload") }

/** Clips made in the last [days] days (null: all time), most viewed first. */
enum class ClipPeriod(val days: Long?) { Week(7), Month(30), AllTime(null) }

/**
 * A channel's page: the channel (Twitch's API for the user and stream, the website's GQL for the rest), its
 * schedule, and its videos and clips a page at a time (read when their tab first shows).
 */
@HiltViewModel
class ChannelProfileViewModel @Inject constructor(
    savedState: SavedStateHandle,
    private val helix: HelixClient,
    private val gql: ViewerGql,
    session: SessionStore,
) : ViewModel() {
    /** Videos and clips come from Twitch's API, which guests can't use. */
    val loggedIn = session.account != null
    val login = savedState.toRoute<ChannelProfileRoute>().login.lowercase()

    private val _ui = MutableStateFlow(ProfileUi(login))
    val ui: StateFlow<ProfileUi> = _ui.asStateFlow()

    private val _videoFilter = MutableStateFlow(VideoFilter.All)
    val videoFilter: StateFlow<VideoFilter> = _videoFilter.asStateFlow()
    private val _videos = MutableStateFlow(Paged<Video>())
    val videos: StateFlow<Paged<Video>> = _videos.asStateFlow()

    private val _clipPeriod = MutableStateFlow(ClipPeriod.Week)
    val clipPeriod: StateFlow<ClipPeriod> = _clipPeriod.asStateFlow()
    private val _clips = MutableStateFlow(Paged<Clip>())
    val clips: StateFlow<Paged<Clip>> = _clips.asStateFlow()

    /** Live channels Twitch suggests here: null until read; empty when none (or they couldn't be read). */
    private val _suggestions = MutableStateFlow<List<ChannelProfile.Suggestion>?>(null)
    val suggestions: StateFlow<List<ChannelProfile.Suggestion>?> = _suggestions.asStateFlow()
    private val _suggestionsFailed = MutableStateFlow(false)
    val suggestionsFailed: StateFlow<Boolean> = _suggestionsFailed.asStateFlow()
    private var suggestionsJob: Job? = null

    private var videosJob: Job? = null
    private var clipsJob: Job? = null

    init {
        refresh()
    }

    /** Reads the channel again (and its videos and clips, if they were read). */
    fun refresh() {
        _ui.update { it.copy(loading = true, failed = false) }
        viewModelScope.launch {
            coroutineScope {
                val user = async { catching { helix.getUsers(logins = listOf(login)).firstOrNull() } }
                val profile = async { catching { gql.channelProfile(login) } }
                val stream = async { catching { helix.getStreams(userLogins = listOf(login)).firstOrNull() } }
                val u = user.await()
                val p = profile.await()
                val s = stream.await()
                p.exceptionOrNull()?.let { DebugLog.warn("profile", "Channel page details not available (${it.javaClass.simpleName})") }
                val helixUser = u.getOrNull()
                val gqlProfile = p.getOrNull()
                val bothRead = u.isSuccess && p.isSuccess
                _ui.update {
                    it.copy(
                        user = helixUser ?: gqlProfile?.toUser() ?: it.user,
                        profile = gqlProfile ?: it.profile,
                        stream = s.getOrNull(),
                        loading = false,
                        notFound = bothRead && helixUser == null && gqlProfile == null,
                        failed = helixUser == null && gqlProfile == null && !bothRead,
                    )
                }
            }
            val id = _ui.value.user?.id ?: return@launch
            catching { helix.getSchedule(id, first = SCHEDULE_COUNT) }.onSuccess { sch -> _ui.update { it.copy(schedule = sch) } }
            if (_suggestions.value != null) loadSuggestions()
            if (_videos.value.loaded) loadVideos(reset = true)
            if (_clips.value.loaded) loadClips(reset = true)
        }
    }

    /** Reads the suggested channels (again). */
    fun loadSuggestions() {
        if (suggestionsJob?.isActive == true) return
        _suggestionsFailed.value = false
        suggestionsJob = viewModelScope.launch {
            catching { gql.channelSuggestions(login) }
                .onSuccess { _suggestions.value = it }
                .onFailure {
                    DebugLog.warn("profile", "Suggestions not available (${it.javaClass.simpleName})")
                    _suggestionsFailed.value = true
                    _suggestions.value = _suggestions.value ?: emptyList()
                }
        }
    }

    fun setVideoFilter(filter: VideoFilter) {
        if (_videoFilter.value == filter) return
        _videoFilter.value = filter
        loadVideos(reset = true)
    }

    fun setClipPeriod(period: ClipPeriod) {
        if (_clipPeriod.value == period) return
        _clipPeriod.value = period
        loadClips(reset = true)
    }

    /** The first page ([reset], or when none was read yet) or the next one. */
    fun loadVideos(reset: Boolean = false) {
        val id = _ui.value.user?.id ?: return
        val now = _videos.value
        if (!reset && (now.loading || (now.loaded && !now.more))) return
        if (reset) videosJob?.cancel()
        val after = if (reset) null else now.cursor
        _videos.update { if (reset) Paged(loading = true) else it.copy(loading = true, failed = false) }
        val filter = _videoFilter.value
        videosJob = viewModelScope.launch {
            catching { helix.getVideos(id, filter.type, PAGE, after) }
                .onSuccess { page -> _videos.update { it.next(page) } }
                .onFailure { _videos.update { p -> p.copy(loading = false, loaded = true, failed = true) } }
        }
    }

    fun loadClips(reset: Boolean = false) {
        val id = _ui.value.user?.id ?: return
        val now = _clips.value
        if (!reset && (now.loading || (now.loaded && !now.more))) return
        if (reset) clipsJob?.cancel()
        val after = if (reset) null else now.cursor
        _clips.update { if (reset) Paged(loading = true) else it.copy(loading = true, failed = false) }
        val since = _clipPeriod.value.days?.let { Instant.now().minus(it, ChronoUnit.DAYS).truncatedTo(ChronoUnit.SECONDS).toString() }
        clipsJob = viewModelScope.launch {
            catching { helix.getChannelClips(id, since, PAGE, after) }
                .onSuccess { page -> _clips.update { it.next(page) } }
                .onFailure { _clips.update { p -> p.copy(loading = false, loaded = true, failed = true) } }
        }
    }

    private fun <T> Paged<T>.next(page: HelixPage<T>) =
        copy(items = items + page.data, cursor = page.nextCursor, loading = false, loaded = true, failed = false)

    private fun ChannelProfile.toUser() = User(id, login.ifEmpty { this@ChannelProfileViewModel.login }, displayName, profileImageUrl.orEmpty(), description, "", createdAt.orEmpty())

    private companion object {
        const val PAGE = 20
        const val SCHEDULE_COUNT = 6
    }
}
