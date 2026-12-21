package app.ultraviolet.ui.home

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.ultraviolet.channels.ChannelDirectory
import app.ultraviolet.channels.Contact
import app.ultraviolet.channels.NetworkContacts
import app.ultraviolet.follows.Follows
import app.ultraviolet.session.SessionStore
import app.ultraviolet.twitch.helix.Category
import app.ultraviolet.twitch.helix.ChannelSearchResult
import app.ultraviolet.twitch.helix.HelixClient
import app.ultraviolet.twitch.helix.Stream
import app.ultraviolet.twitch.helix.getStreamsByGames
import app.ultraviolet.twitch.helix.getTopGames
import app.ultraviolet.twitch.helix.searchCategories
import app.ultraviolet.ui.common.NetworkDiagnostics
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

data class BrowseState(
    val categories: List<Category>? = null,
    val topStreams: List<Stream>? = null,
    /** Live channels in the categories the user's live follows stream in (Helix has no recommendations). */
    val recommended: List<Stream> = emptyList(),
    val recommendedFrom: List<String> = emptyList(),
    val query: String = "",
    val searchChannels: List<ChannelSearchResult> = emptyList(),
    val searchCategories: List<Category> = emptyList(),
    val searching: Boolean = false,
    val refreshing: Boolean = false,
    val error: String? = null,
    val loadedAtMs: Long = 0,
    /** Searching live streams with this tag (a tag tapped on a stream), instead of the text [query]. */
    val tag: String? = null,
    /** The tag's results; null while the first search for it runs. */
    val tagResults: TagResults? = null,
    val tagLoading: Boolean = false,
    /** Browse › Networking (see [NetworkContacts]); null until loaded. */
    val network: List<NetworkEntry>? = null,
)

/** A Networking contact and, if they are live, their stream. */
data class NetworkEntry(val contact: Contact, val stream: Stream?)

/** [this] without the muted channels' streams and contacts. Pure. */
fun BrowseState.without(muted: Set<String>): BrowseState = if (muted.isEmpty()) this else copy(
    topStreams = topStreams?.let { app.ultraviolet.channels.MutedChannels.visible(it, muted) },
    recommended = app.ultraviolet.channels.MutedChannels.visible(recommended, muted),
    tagResults = tagResults?.let { it.copy(streams = app.ultraviolet.channels.MutedChannels.visible(it.streams, muted)) },
    network = network?.filter { it.contact.id !in muted },
)

/** What "recommended" means here: the categories you watch most, and those most of your live follows are in right now. */
object Recommendations {
    /** Up to [max] (id, name) categories, by how many of [followedLive] stream in them, then by their viewers. */
    fun categories(followedLive: List<Stream>, max: Int = 3): List<Pair<String, String>> =
        followedLive.filter { it.gameId.isNotBlank() }
            .groupBy { it.gameId }
            .entries
            .sortedWith(compareByDescending<Map.Entry<String, List<Stream>>> { it.value.size }.thenByDescending { e -> e.value.sumOf { it.viewerCount } })
            .take(max)
            .map { it.key to it.value.first().gameName }

    /** [watched] categories first (up to 2, so follows still get a say), then [followed] ones; [max] in all. */
    fun merge(watched: List<Pair<String, String>>, followed: List<Pair<String, String>>, max: Int = 3): List<Pair<String, String>> =
        (watched.filter { it.first.isNotBlank() }.take(2) + followed).distinctBy { it.first }.take(max)

    /** [streams] without the channels already followed. */
    fun unfollowed(streams: List<Stream>, followedIds: Set<String>, max: Int = 12): List<Stream> =
        streams.filter { it.userId !in followedIds }.distinctBy { it.userId }.take(max)
}

/** Browse: search, recommendations, top categories, top streams. Guests get the top streams only (no Helix). */
@HiltViewModel
class BrowseViewModel @Inject constructor(
    private val helix: HelixClient,
    private val directory: ChannelDirectory,
    private val follows: Follows,
    private val session: SessionStore,
    @ApplicationContext private val context: Context,
    private val tags: TagStreamSearch,
    private val network: NetworkContacts,
    private val homePrefs: HomePrefs,
    mutedChannels: app.ultraviolet.channels.MutedChannels,
    private val watchTime: app.ultraviolet.stats.WatchTime,
) : ViewModel() {
    private val _state = MutableStateFlow(BrowseState())
    /** The page without muted channels (MutedChannels); searching by name still finds them. */
    val state: StateFlow<BrowseState> = combine(_state, mutedChannels.ids) { s, muted -> s.without(muted) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, BrowseState())
    /** Just the tag being searched (the start screen's back button needs it, not the whole state). */
    val activeTag: StateFlow<String?> = _state.map { it.tag }.distinctUntilChanged().stateIn(viewModelScope, SharingStarted.Eagerly, null)
    val loggedIn: Boolean get() = session.account != null
    /** Browse's quick filter tags (QuickFilters.kt). */
    val quickFilters: StateFlow<List<String>> = homePrefs.quickFilters.stateIn(viewModelScope, SharingStarted.Eagerly, QuickFilters.DEFAULTS)
    fun addQuickFilter(tag: String) = viewModelScope.launch { homePrefs.updateQuickFilters { QuickFilters.add(it, tag) } }
    fun removeQuickFilter(tag: String) = viewModelScope.launch { homePrefs.updateQuickFilters { QuickFilters.remove(it, tag) } }
    fun resetQuickFilters() = viewModelScope.launch { homePrefs.updateQuickFilters(null) }
    private var searchJob: Job? = null
    private var loadJob: Job? = null
    /** Counts the loads: a cancelled one finishes after the next has started and must leave "refreshing" alone. */
    private var loadRun = 0
    private var tagJob: Job? = null
    private var contacts: List<Contact> = emptyList()

    init {
        refresh()
        // New replies and raids show up without a reload (live state comes with the next refresh).
        viewModelScope.launch {
            network.ranked.collect { list ->
                contacts = list
                _state.update { s ->
                    val live = s.network.orEmpty().mapNotNull { it.stream }.associateBy { it.userId }
                    s.copy(network = networkEntries(list, live))
                }
            }
        }
    }

    private fun networkEntries(list: List<Contact>, live: Map<String, Stream>) =
        list.map { NetworkEntry(it, live[it.id]) }.sortedByDescending { it.stream != null }

    /** Which Networking contacts are live: one `GET /streams` per 100. */
    private suspend fun loadNetworkLive() {
        val list = contacts
        if (list.isEmpty()) return
        val live = directory.liveStreams(list.map { it.id }).associateBy { it.userId }
        _state.update { it.copy(network = networkEntries(contacts, live)) }
    }

    fun refresh() {
        _state.value.tag?.let(::searchTag)
        loadJob?.cancel()
        val run = ++loadRun
        _state.update { it.copy(refreshing = true, error = null) }
        loadJob = viewModelScope.launch {
            try {
                coroutineScope {
                    val top = async { directory.topStreams() }
                    val categories = async { if (loggedIn) helix.getTopGames(first = 20).data else null }
                    val recommended = async { if (loggedIn) runCatching { recommend() }.getOrNull() else null }
                    if (loggedIn) launch { runCatching { loadNetworkLive() } }
                    // Each stream once: the grid's keys are the stream ids, and a repeated key crashes it.
                    val streams = top.await().distinctBy { it.id }
                    _state.update { it.copy(topStreams = streams, categories = categories.await()) }
                    recommended.await()?.let { (from, streams) -> _state.update { it.copy(recommended = streams, recommendedFrom = from) } }
                }
                _state.update { it.copy(loadedAtMs = System.currentTimeMillis()) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update { it.copy(error = NetworkDiagnostics.explain(context, e)) }
            } finally {
                if (run == loadRun) _state.update { it.copy(refreshing = false) }
            }
        }
    }

    fun refreshIfOlderThan(maxAgeMs: Long) {
        if (System.currentTimeMillis() - _state.value.loadedAtMs >= maxAgeMs && !_state.value.refreshing) refresh()
    }

    /**
     * One `GET /streams` with up to 3 category ids: the categories watched most in the app lately (watch stats),
     * then those of the (cached) live follows.
     */
    private suspend fun recommend(): Pair<List<String>, List<Stream>>? {
        val live = follows.liveStreams()
        val categories = Recommendations.merge(watchTime.topCategories(), Recommendations.categories(live))
        if (categories.isEmpty()) return null
        val streams = helix.getStreamsByGames(categories.map { it.first }, first = 40).data
        return categories.map { it.second } to Recommendations.unfollowed(streams, live.map { it.userId }.toSet())
    }

    private var openJob: Job? = null

    /**
     * Enter on a typed name does what tapping that result does: the stream if they're live, their channel page if not.
     * Uses the results already shown, else looks the name up; guests, or a name not found, go to the stream as before.
     */
    fun openTyped(login: String, open: (login: String, live: Boolean) -> Unit) {
        openJob?.cancel()
        val shown = _state.value.searchChannels.firstOrNull { it.login.equals(login, ignoreCase = true) }
        if (shown != null || !loggedIn) {
            open(shown?.login ?: login, shown?.isLive ?: true)
            return
        }
        openJob = viewModelScope.launch {
            val live = try {
                helix.searchChannels(login, first = 20).firstOrNull { it.login.equals(login, ignoreCase = true) }?.isLive
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                null
            }
            open(login, live ?: true)
        }
    }

    /** Searches channels and categories after a short pause in typing (logged in only; guests open by name). */
    fun search(query: String) {
        // Typing replaces a tag search.
        if (query.isNotEmpty()) clearTag()
        _state.update { it.copy(query = query) }
        searchJob?.cancel()
        openJob?.cancel()
        val q = query.trim()
        if (q.length < 2 || !loggedIn) {
            _state.update { it.copy(searchChannels = emptyList(), searchCategories = emptyList(), searching = false) }
            return
        }
        searchJob = viewModelScope.launch {
            delay(SEARCH_DELAY_MS)
            _state.update { it.copy(searching = true) }
            try {
                coroutineScope {
                    val channels = async { helix.searchChannels(q, first = 20) }
                    val categories = async { runCatching { helix.searchCategories(q, first = 10) }.getOrDefault(emptyList()) }
                    // Live channels first, as Twitch's own search does.
                    _state.update {
                        it.copy(searchChannels = channels.await().sortedByDescending { c -> c.isLive }, searchCategories = categories.await())
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update { it.copy(error = NetworkDiagnostics.explain(context, e)) }
            } finally {
                _state.update { it.copy(searching = false) }
            }
        }
    }

    /** Live streams with [tag] (see [TagStreamSearch]); the text search is cleared. */
    fun searchTag(tag: String) {
        val clean = tag.trim()
        if (clean.isEmpty()) return
        searchJob?.cancel()
        tagJob?.cancel()
        _state.update {
            it.copy(
                query = "", searchChannels = emptyList(), searchCategories = emptyList(), searching = false,
                tag = clean, tagResults = it.tagResults?.takeIf { r -> r.tag.equals(clean, ignoreCase = true) }, tagLoading = true,
            )
        }
        tagJob = viewModelScope.launch {
            try {
                val results = tags.search(clean, loaded = ::loadedStreams)
                _state.update { if (it.tag == clean) it.copy(tagResults = results) else it }
            } finally {
                _state.update { if (it.tag == clean) it.copy(tagLoading = false) else it }
            }
        }
    }

    fun clearTag() {
        if (_state.value.tag == null) return
        tagJob?.cancel()
        _state.update { it.copy(tag = null, tagResults = null, tagLoading = false) }
    }

    /** What the app has loaded anyway: Browse's lists and the live follows (cached). */
    private suspend fun loadedStreams(): List<Stream> {
        val s = _state.value
        val followed = if (loggedIn) runCatching { follows.liveStreams() }.getOrDefault(emptyList()) else emptyList()
        return s.recommended + s.topStreams.orEmpty() + followed
    }

    private companion object {
        const val SEARCH_DELAY_MS = 400L
    }
}
