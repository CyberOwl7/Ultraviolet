package app.ultraviolet.ui.home

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.ultraviolet.background.screenScope
import app.ultraviolet.channels.ChannelDirectory
import app.ultraviolet.channels.Contact
import app.ultraviolet.channels.NetworkContacts
import app.ultraviolet.debug.DebugLog
import app.ultraviolet.follows.Follows
import app.ultraviolet.session.SessionStore
import app.ultraviolet.streaks.CreatorSupport
import app.ultraviolet.twitch.catching
import app.ultraviolet.twitch.helix.Category
import app.ultraviolet.twitch.helix.ChannelSearchResult
import app.ultraviolet.twitch.helix.HelixClient
import app.ultraviolet.twitch.helix.Stream
import app.ultraviolet.twitch.helix.getStreamsByGames
import app.ultraviolet.twitch.helix.getTopGames
import app.ultraviolet.twitch.helix.searchCategories
import app.ultraviolet.twitch.orElse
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
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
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
    /** The Partners (verified) among [searchChannels], by ID. */
    val verified: Set<String> = emptySet(),
    /** The text the search results shown are for (null until a search has answered). */
    val searchedFor: String? = null,
    /** The app creator's channel while it tops the search ([withCreator]); then it isn't in [searchChannels]. */
    val creator: ChannelSearchResult? = null,
    val searchCategories: List<Category> = emptyList(),
    val searching: Boolean = false,
    /** Why the last search didn't work. */
    val searchError: String? = null,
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
) {
    /** Twitch answered the search for the text typed now, with no channel and no category. */
    val nothingFound: Boolean
        get() = !searching && query.isNotBlank() && searchedFor == query.trim() &&
            searchChannels.isEmpty() && searchCategories.isEmpty() && creator == null
}

/** A Networking contact and, if they are live, their stream. */
data class NetworkEntry(val contact: Contact, val stream: Stream?)

/** [this] without the muted channels' streams and contacts. Pure. */
fun BrowseState.without(muted: Set<String>): BrowseState = if (muted.isEmpty()) this else copy(
    topStreams = topStreams?.let { app.ultraviolet.channels.MutedChannels.visible(it, muted) },
    recommended = app.ultraviolet.channels.MutedChannels.visible(recommended, muted),
    tagResults = tagResults?.let { it.copy(streams = app.ultraviolet.channels.MutedChannels.visible(it.streams, muted)) },
    network = network?.filter { it.contact.id !in muted },
)

/** [this] with the app creator's channel on top of the search while it belongs there; [creator] null: switched off. Pure. */
fun BrowseState.withCreator(creator: ChannelSearchResult?): BrowseState =
    if (creator == null || !ChannelRanking.pinsCreator(query, creator)) this
    else copy(creator = creator, searchChannels = searchChannels.filter { it.id != creator.id })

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
    private val creatorSupport: CreatorSupport,
) : ViewModel(screenScope()) {
    private val _state = MutableStateFlow(BrowseState())
    /** The app creator's channel for the top of the search; null until the search box first opens. */
    private val creator = MutableStateFlow<ChannelSearchResult?>(null)
    private var creatorJob: Job? = null
    private var creatorLoadedAtMs = 0L
    private val pinCreator = creatorSupport.prefs.map { it.pinInSearch }.distinctUntilChanged().onStart { emit(false) }
    /**
     * The page without muted channels (MutedChannels); searching by name still finds them. The creator's channel tops
     * the search unless that is switched off or the channel is muted.
     */
    val state: StateFlow<BrowseState> = combine(_state, mutedChannels.ids, creator, pinCreator) { s, muted, c, pin ->
        s.without(muted).withCreator(c?.takeIf { pin && it.id !in muted })
    }
        .stateIn(viewModelScope, SharingStarted.Eagerly, BrowseState())
    /** The search text as typed, at once: [state] follows a moment later, and a text field fed from that loses letters. */
    var typed by mutableStateOf("")
        private set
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
        _state.update { it.copy(refreshing = true, error = null) }
        loadJob = viewModelScope.launch {
            try {
                coroutineScope {
                    val top = async { directory.topStreams() }
                    val categories = async { catching { if (loggedIn) helix.getTopGames(first = 20).data else null } }
                    val recommended = async { if (loggedIn) runCatching { recommend() }.getOrNull() else null }
                    if (loggedIn) launch { runCatching { loadNetworkLive() } }
                    // Each stream once: the grid's keys are the stream ids, and a repeated key crashes it.
                    val streams = top.await().distinctBy { it.id }
                    _state.update { it.copy(topStreams = streams) }
                    val games = categories.await()
                    games.onSuccess { found -> _state.update { it.copy(categories = found) } }
                    recommended.await()?.let { (from, streams) -> _state.update { it.copy(recommended = streams, recommendedFrom = from) } }
                    games.getOrThrow() // what loaded is shown; the error says the categories are missing
                }
                _state.update { it.copy(loadedAtMs = System.currentTimeMillis()) }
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

    /** The search box opened: shows the creator's channel at once, then with its picture and whether it is live. */
    fun loadCreator() {
        if (creatorJob?.isActive == true || System.currentTimeMillis() - creatorLoadedAtMs < CREATOR_TTL_MS) return
        creatorJob = viewModelScope.launch {
            // Switched off: nothing is asked of Twitch until it is switched on.
            creatorSupport.prefs.first { it.pinInSearch }
            val id = CreatorSupport.CREATOR_ID
            if (creator.value == null) {
                val login = creatorSupport.login.first()
                creator.value = ChannelSearchResult(id = id, login = login, displayName = login)
            }
            catching {
                val user = directory.usersById(listOf(id)).firstOrNull() ?: return@launch
                val stream = directory.stream(user)
                creator.value = ChannelSearchResult(
                    id = id, login = user.login, displayName = user.displayName, gameName = stream?.gameName.orEmpty(),
                    isLive = stream != null, thumbnailUrl = user.profileImageUrl, title = stream?.title.orEmpty(),
                )
                creatorLoadedAtMs = System.currentTimeMillis()
                creatorSupport.sawLogin(id, user.login)
            }.orElse { e -> DebugLog.warn("home", "Creator channel not loaded (${e.javaClass.simpleName})") }
        }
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
            val found = catching { helix.searchChannels(login, first = 20) }.orElse { emptyList() }
            open(login, found.firstOrNull { it.login.equals(login, ignoreCase = true) }?.isLive ?: true)
        }
    }

    /** Searches channels and categories after a short pause in typing (logged in only; guests open by name). */
    fun search(query: String) {
        // Typing replaces a tag search.
        if (query.isNotEmpty()) clearTag()
        typed = query
        _state.update { it.copy(query = query, searchError = null) }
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
                    val channels = async {
                        val found = helix.searchChannels(q, first = SEARCH_CANDIDATES)
                        // Without sizes the results are still ranked by name and live state.
                        val stats = catching { directory.stats(found.map { it.id }.distinct()) }.orElse { emptyMap() }
                        ChannelRanking.rank(q, found, stats).take(SEARCH_SHOWN) to stats.filterValues { it.partner }.keys
                    }
                    val categories = async { runCatching { helix.searchCategories(q, first = 10) }.getOrDefault(emptyList()) }
                    val (ranked, verified) = channels.await()
                    val foundCategories = categories.await()
                    _state.update { it.copy(searchChannels = ranked, verified = verified, searchCategories = foundCategories, searchedFor = q) }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update { it.copy(searchError = NetworkDiagnostics.explain(context, e)) }
            } finally {
                _state.update { it.copy(searching = false) }
            }
        }
    }

    /** The typed search once more, after it failed. */
    fun searchAgain() = search(typed)

    /** Live streams with [tag] (see [TagStreamSearch]); the text search is cleared. */
    fun searchTag(tag: String) {
        val clean = tag.trim()
        if (clean.isEmpty()) return
        searchJob?.cancel()
        tagJob?.cancel()
        typed = ""
        _state.update {
            it.copy(
                query = "", searchError = null, searchChannels = emptyList(), searchCategories = emptyList(), searching = false,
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
        /** More than is shown: Twitch's order puts large channels anywhere in the list. */
        const val SEARCH_CANDIDATES = 60
        const val SEARCH_SHOWN = 30
        const val CREATOR_TTL_MS = 60_000L
    }
}
