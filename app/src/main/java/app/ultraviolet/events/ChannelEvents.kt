package app.ultraviolet.events

import app.ultraviolet.debug.DebugLog
import app.ultraviolet.live.LiveEventsPrefs
import app.ultraviolet.twitch.catching
import app.ultraviolet.twitch.events.ChannelNow
import app.ultraviolet.twitch.events.ChannelNowGql
import app.ultraviolet.twitch.events.ChannelNowGql.Part
import app.ultraviolet.twitch.events.ChannelNowUpdates
import app.ultraviolet.twitch.events.EventBar
import app.ultraviolet.twitch.events.EventBarGql
import app.ultraviolet.twitch.events.EventBook
import app.ultraviolet.twitch.live.HermesClient
import app.ultraviolet.twitch.live.HermesEvent
import app.ultraviolet.twitch.live.LiveTopics
import app.ultraviolet.twitch.orElse
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton

/** A bar of the event book with its live [values] filled in. */
data class LiveBar(val bar: EventBar, val values: Map<String, String> = emptyMap())

/** Everything for the bars over a channel's chat. */
data class EventsNow(val now: ChannelNow = ChannelNow(), val book: EventBook = EventBook(), val bars: List<LiveBar> = emptyList())

/**
 * What runs in a channel besides its stream, while collected: read when the channel opens, kept current by the website's live
 * topics, and read again now and then (an event that begins sends nothing before the first gift). With it the bars that come
 * from the event book ([EventBooks]). Fails softly: what Twitch refuses is missing.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@Singleton
class ChannelEvents @Inject constructor(
    private val gql: ChannelNowGql,
    private val barGql: EventBarGql,
    private val hermes: HermesClient,
    private val books: EventBooks,
    private val prefs: EventPrefs,
    private val live: LiveEventsPrefs,
) {
    /** What the user wants to see and nothing speaks against ([EventBook.off]); empty while live events are off. */
    val shown: Flow<Set<EventPrefs.Kind>> = combine(prefs.shown, live.enabled, books.book) { kinds, on, book ->
        when {
            !on -> emptySet()
            EventBook.Off.EXTENSIONS in book.off -> kinds - EventPrefs.Kind.Extensions
            else -> kinds
        }
    }.distinctUntilChanged()

    /** For [channelId], whose stream's category (ID, or null) is [category]. */
    fun follow(channelId: String, category: Flow<String?>): Flow<EventsNow> {
        books.refresh()
        val parts = combine(shown, books.book) { kinds, book -> parts(kinds, book.off) }.distinctUntilChanged()
        return combine(parts.flatMapLatest { now(channelId, it) }, books.book, bars(channelId, category), ::EventsNow)
    }

    private fun now(channelId: String, wanted: Set<Part>): Flow<ChannelNow> = if (wanted.isEmpty()) flowOf(ChannelNow()) else channelFlow {
        val state = MutableStateFlow(ChannelNow())
        val asks = Channel<Unit>(Channel.CONFLATED)
        launch { state.collect { send(it) } }
        launch {
            for (ask in asks) {
                val ok = catching { gql.read(channelId, wanted) }.orElse { e ->
                    DebugLog.warn(TAG, "Events of the channel not read: ${e.javaClass.simpleName}")
                    null
                }
                if (ok != null) state.value = newer(state.value, ok)
                else launch { delay(RETRY_MS); asks.trySend(Unit) }
                // A busy channel changes all the time: what comes meanwhile is one question after this.
                delay(REREAD_MS)
            }
        }
        launch {
            while (true) {
                asks.trySend(Unit)
                books.refresh()
                delay(EVERY_MS)
            }
        }
        // The boards' topics have the period in their names, so they come with the answer.
        state.map { now -> (topics(channelId, wanted) + now.leaderboards.mapNotNull { it.topic }).toSet() }.distinctUntilChanged().collectLatest { topics ->
            topics.map { hermes.topic(it) }.merge().filterIsInstance<HermesEvent.Message>().collect { m ->
                val result = ChannelNowUpdates.apply(state.value, m.topic, m.type, m.payload)
                state.value = result.now
                if (result.reread) asks.trySend(Unit)
            }
        }
    }

    private fun bars(channelId: String, category: Flow<String?>): Flow<List<LiveBar>> =
        combine(shown, books.book, category, every(BAR_CLOCK_MS)) { kinds, book, categoryId, _ ->
            if (EventPrefs.Kind.Events in kinds) book.barsFor(channelId, categoryId, System.currentTimeMillis()) else emptyList()
        }.distinctUntilChanged().flatMapLatest { list ->
            if (list.isEmpty()) flowOf(emptyList()) else combine(list.map { bar(it, channelId) }) { it.filterNotNull() }
        }

    private fun bar(bar: EventBar, channelId: String): Flow<LiveBar?> {
        val source = bar.source ?: return flowOf(LiveBar(bar))
        val news = source.topic?.let { t -> hermes.topic(t.replace("{channel}", channelId)).filterIsInstance<HermesEvent.Message>().map { } } ?: emptyFlow()
        return flow {
            merge(every(source.everySeconds * 1_000L), news).conflate().collect {
                emit(
                    catching { barGql.read(source, channelId)?.let { LiveBar(bar, it) } }.orElse { e ->
                        DebugLog.warn(TAG, "An event bar's numbers aren't available: ${e.javaClass.simpleName}")
                        null
                    },
                )
                delay(REREAD_MS)
            }
        }.onStart { emit(null) }.distinctUntilChanged()
    }

    private fun every(ms: Long): Flow<Unit> = flow {
        while (true) {
            emit(Unit)
            delay(ms)
        }
    }

    companion object {
        private const val TAG = "events"
        private const val REREAD_MS = 10_000L
        private const val RETRY_MS = 60_000L
        private const val EVERY_MS = 10 * 60_000L
        private const val BAR_CLOCK_MS = 60_000L

        /** What to ask Twitch for, with the bars in [kinds] on and those in [off] ([EventBook.off]) off. */
        internal fun parts(kinds: Set<EventPrefs.Kind>, off: Set<String>): Set<Part> = buildSet {
            fun part(kind: EventPrefs.Kind, name: String, part: Part) { if (kind in kinds && name !in off) add(part) }
            part(EventPrefs.Kind.Events, EventBook.Off.GIFTS, Part.Gifts)
            part(EventPrefs.Kind.Leaderboards, EventBook.Off.LEADERBOARDS, Part.Leaderboards)
            part(EventPrefs.Kind.Goals, EventBook.Off.GOALS, Part.Goals)
            part(EventPrefs.Kind.Goals, EventBook.Off.CHARITY, Part.Charity)
            part(EventPrefs.Kind.Sponsors, EventBook.Off.SPONSORS, Part.Sponsors)
        }

        private fun topics(channelId: String, wanted: Set<Part>): List<String> = wanted.mapNotNull {
            when (it) {
                Part.Gifts -> ChannelNowUpdates.gifts(channelId)
                Part.Goals -> LiveTopics.goals(channelId)
                Part.Sponsors -> ChannelNowUpdates.sponsors(channelId)
                Part.Charity -> ChannelNowUpdates.charity(channelId)
                Part.Leaderboards -> null
            }
        }

        /** Twitch's [fresh] answer over what is [known]: gifts that came live while it was on its way aren't taken back. */
        internal fun newer(known: ChannelNow, fresh: ChannelNow): ChannelNow {
            val a = known.gifts ?: return fresh
            val b = fresh.gifts ?: return fresh
            if (a.id != b.id || a.total <= b.total) return fresh
            return fresh.copy(gifts = b.copy(filling = a.filling, goal = a.goal, progress = a.progress, total = a.total))
        }
    }
}
