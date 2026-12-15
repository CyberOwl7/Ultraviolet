package app.ultraviolet.ui.home

import app.ultraviolet.debug.DebugLog
import app.ultraviolet.session.SessionStore
import app.ultraviolet.twitch.catching
import app.ultraviolet.twitch.gql.GqlTagStreams
import app.ultraviolet.twitch.gql.TagStreamsPage
import app.ultraviolet.twitch.helix.ChannelSearchResult
import app.ultraviolet.twitch.helix.HelixClient
import app.ultraviolet.twitch.helix.Stream
import app.ultraviolet.twitch.orElse
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import okhttp3.OkHttpClient
import javax.inject.Inject
import javax.inject.Singleton

/**
 * A tag search asked for from outside the start screen (a tag on the channel screen): AppNav goes back to the start
 * screen, which picks the tag up here, opens Browse and searches it.
 */
object TagSearchRequests {
    private val _pending = MutableStateFlow<String?>(null)
    val pending: StateFlow<String?> = _pending.asStateFlow()

    fun request(tag: String) {
        _pending.value = tag.trim().ifBlank { null }
    }

    /** The start screen took [tag]. */
    fun consume(tag: String) = _pending.update { if (it == tag) null else it }
}

/** Where tag results came from, best first. */
enum class TagSource {
    /** Twitch's own tag directory (website API): all live streams with the tag, most viewers first. */
    Directory,

    /** Helix channel search for the tag's word, keeping live channels that carry the tag. */
    ChannelSearch,

    /** Only the streams already loaded in the app (both the above failed). */
    Loaded,
}

data class TagResults(
    val tag: String,
    val streams: List<Stream>,
    val source: TagSource,
    /** Twitch has more live streams with this tag than shown (the directory hands out 30). */
    val more: Boolean = false,
)

/** Pure parts of the tag search (tests). */
object TagMatch {
    fun has(tags: List<String>, tag: String): Boolean = tags.any { it.equals(tag.trim(), ignoreCase = true) }

    /** IDs of live channels in a channel search that carry [tag] (the search also matches names and titles). */
    fun liveTaggedIds(results: List<ChannelSearchResult>, tag: String): List<String> =
        results.filter { it.isLive && has(it.tags, tag) }.map { it.id }.distinct()

    /** The loaded streams with [tag], most viewers first, each channel once. */
    fun loaded(streams: List<Stream>, tag: String): List<Stream> =
        streams.filter { has(it.tags, tag) }.distinctBy { it.userId }.sortedByDescending { it.viewerCount }

    /**
     * Tries [directory], then [channelSearch] (null: not available, e.g. as a guest), then [loaded]. A source that
     * fails or finds nothing hands over to the next; the last one's (maybe empty) answer is kept. [onFailure] gets
     * each failure (for the debug log).
     */
    suspend fun search(
        tag: String,
        directory: suspend () -> TagStreamsPage,
        channelSearch: (suspend () -> List<Stream>)?,
        loaded: suspend () -> List<Stream>,
        onFailure: (TagSource, Exception) -> Unit = { _, _ -> },
    ): TagResults {
        catching {
            val page = directory()
            if (page.streams.isNotEmpty()) return TagResults(tag, page.streams, TagSource.Directory, page.more)
        }.orElse { e ->
            onFailure(TagSource.Directory, e)
        }
        if (channelSearch != null) {
            catching {
                val streams = channelSearch()
                if (streams.isNotEmpty()) return TagResults(tag, streams, TagSource.ChannelSearch)
            }.orElse { e ->
                onFailure(TagSource.ChannelSearch, e)
            }
        }
        return TagResults(tag, loaded(), TagSource.Loaded)
    }
}

/**
 * Live streams with a tag: Twitch's tag directory ([GqlTagStreams], no login needed), else Helix channel search
 * (logged in), else the streams the app has loaded ([loaded] is asked for those).
 */
@Singleton
class TagStreamSearch @Inject constructor(
    http: OkHttpClient,
    private val helix: HelixClient,
    private val session: SessionStore,
) {
    private val gql = GqlTagStreams(http)

    suspend fun search(tag: String, loaded: suspend () -> List<Stream>): TagResults {
        val clean = tag.trim()
        val result = TagMatch.search(
            tag = clean,
            directory = { gql.streams(clean) },
            channelSearch = if (session.account != null) {
                {
                    val ids = TagMatch.liveTaggedIds(helix.searchChannels(clean, liveOnly = true, first = 100), clean)
                    if (ids.isEmpty()) emptyList() else helix.getStreams(userIds = ids.take(100)).sortedByDescending { it.viewerCount }
                }
            } else {
                null
            },
            loaded = { TagMatch.loaded(loaded(), clean) },
            // No tag or names in the log: only which source failed and how.
            onFailure = { source, e -> DebugLog.warn("tags", "tag search: ${source.name} failed (${e.javaClass.simpleName})") },
        )
        DebugLog.log("tags", "tag search: ${result.streams.size} streams from ${result.source.name}")
        return result
    }
}
