package app.ultraviolet.emotes

import android.content.Context
import app.ultraviolet.R
import app.ultraviolet.channels.twitchChannelUrl
import app.ultraviolet.session.SessionStore
import app.ultraviolet.settings.SettingsStore
import app.ultraviolet.twitch.catching
import app.ultraviolet.twitch.chat.ChatEvent
import app.ultraviolet.twitch.chat.ChatMessage
import app.ultraviolet.twitch.emotes.ChatEmoteWindow
import app.ultraviolet.twitch.emotes.Emote
import app.ultraviolet.twitch.emotes.EmoteCatalog
import app.ultraviolet.twitch.emotes.EmoteHabits
import app.ultraviolet.twitch.emotes.EmoteIndex
import app.ultraviolet.twitch.emotes.EmoteProvider
import app.ultraviolet.twitch.emotes.EmoteRepository
import app.ultraviolet.twitch.emotes.EmoteUsage
import app.ultraviolet.twitch.emotes.RoomEmotes
import app.ultraviolet.twitch.emotes.emotesIn
import app.ultraviolet.twitch.emotes.getChannelEmotes
import app.ultraviolet.twitch.emotes.getGlobalEmotes
import app.ultraviolet.twitch.emotes.getUserEmotes
import app.ultraviolet.twitch.helix.HelixClient
import app.ultraviolet.twitch.helix.User
import app.ultraviolet.twitch.orElse
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject

/**
 * The emotes of one channel screen: the 7TV/BTTV/FFZ [index] of the watched channel, the user's Twitch emotes for
 * it ([twitch]), what of all that can be used here ([catalog], for the picker and autocomplete), and the resolution
 * of chat messages, each against the emotes of the room it was sent in ([RoomEmotes]).
 *
 * Kept out of ChannelViewModel (which other branches edit too): the view model only calls [start] once the
 * channel's user ID is known and runs each incoming event through [resolve]. A new instance per view model.
 *
 * Opening a channel, in this order: the images its chat used most last time are downloaded (and the static ones
 * decoded) at once; its emote sets come from disk if known, then from the network; its own emotes download ahead of
 * the global ones.
 */
class ChatEmotes @Inject constructor(
    private val repository: EmoteRepository,
    /** Per-room emote indexes, shared app-wide; also for chats that mix channels (shared chat, multi-view chat). */
    val rooms: RoomEmotes,
    private val helix: HelixClient,
    private val session: SessionStore,
    private val settings: SettingsStore,
    @ApplicationContext private val context: Context,
    private val prefetcher: EmotePrefetcher,
    private val usageStore: EmoteUsageStore,
    private val owners: EmoteOwners,
    /** Picker and suggestion settings (Settings › Emotes). */
    val prefs: EmotePrefs,
    private val scheduler: EmoteCacheScheduler,
    private val cards: EmoteCards,
) {
    private val _index = MutableStateFlow(EmoteIndex.Empty)
    /** The channel's and global third-party emotes of the providers turned on in Settings. */
    val index: StateFlow<EmoteIndex> = _index.asStateFlow()

    private val _twitch = MutableStateFlow<List<Emote>?>(null)
    /** The Twitch emotes the user has (all of them, as Twitch lists them for this channel); null while loading. */
    val twitch: StateFlow<List<Emote>?> = _twitch.asStateFlow()

    private val _catalog = MutableStateFlow<EmoteCatalog?>(null)
    /** What can be used in this channel; null until the channel is known. */
    val catalog: StateFlow<EmoteCatalog?> = _catalog.asStateFlow()

    /** Favorites, recently and most used. */
    val usage: StateFlow<EmoteUsage> = usageStore.usage

    private val lately = ChatEmoteWindow()

    /** The catalog's emotes by the image chat loads for them, as this chat's use is counted ([EmoteUsageStore.often]). */
    @Volatile private var keyOfImage: Map<String, String> = emptyMap()

    /**
     * What the user sends and picks, here and anywhere, and what this chat uses, right now and over time: for ranking
     * suggestions and the picker's search.
     */
    fun habits(): EmoteHabits {
        val keys = keyOfImage
        val often = HashMap<String, Int>()
        channelId?.let { usageStore.often(it) }?.forEach { (url, n) -> keys[url]?.let { often[it] = n } }
        return EmoteHabits(usage.value, lately.counts(), channelId, often, _catalog.value?.own.orEmpty())
    }

    /** Channels owning Twitch emotes (picker headers), by user ID. */
    val ownerUsers: StateFlow<Map<String, User>> = owners.known

    /** The watched channel's ID, once [start] ran. */
    @Volatile var channelId: String? = null
        private set

    private val reported = HashSet<EmoteProvider>()
    private var scope: CoroutineScope? = null
    private val twitchLock = Mutex()
    private val roomTwitch = ConcurrentHashMap<String, List<Emote>>()
    @Volatile private var twitchGlobals: List<Emote>? = null
    @Volatile private var chatScale = 2
    @Volatile private var dark = true

    /** Keeps [GifPreviews] as the settings say while [scope] lives (also done by [start]). */
    fun followGifSettings(scope: CoroutineScope) {
        scope.launch { prefs.gifPreviews.collect { GifPreviews.enabled = it } }
        scope.launch { prefs.chatGifs.collect { GifPreviews.chatGifs = it } }
    }

    /**
     * Loads the emotes for [channelId] off the main thread (7TV's channel responses can be megabytes of JSON),
     * reloads when the providers change in Settings and every [REFRESH_MS] (the repository only re-fetches what is
     * stale), or after [RETRY_MS] while a provider couldn't be reached. A provider that fails is mentioned once through
     * [onProblem], called on [scope]'s dispatcher.
     */
    fun start(scope: CoroutineScope, channelId: String, onProblem: (String) -> Unit) {
        this.channelId = channelId
        this.scope = scope
        chatScale = prefetcher.chatScale()
        dark = prefetcher.dark()
        scheduler.ensureStarted()
        followGifSettings(scope)
        scope.launch(Dispatchers.Default) {
            // What this chat used most last time: downloaded before anything else.
            prefetcher.enqueue(usageStore.hot(channelId), EmotePrefetcher.Priority.Now)
        }
        scope.launch(Dispatchers.Default) {
            combine(_index, _twitch) { index, twitch -> EmoteCatalog(channelId, twitch.orEmpty(), index) }
                .collect { catalog ->
                    keyOfImage = catalog.usable.associate { EmotePrefetcher.chatUrl(it, chatScale, dark) to it.key }
                    _catalog.value = catalog
                }
        }
        // 7TV changed this channel's set live (LiveEmotes): the picker and autocomplete follow.
        scope.launch { rooms.changed.collect { id -> if (id == channelId) rooms.loadedIndex(id)?.let { _index.value = it } } }
        scope.launch(Dispatchers.Default) {
            settings.emoteProviders.collectLatest { enabled ->
                rooms.setEnabled(enabled)
                // Known from disk: shown at once, while the network copy is checked.
                repository.cachedIndex(channelId, enabled)?.let { publish(channelId, it) }
                var sinceTwitch = 0L
                while (true) {
                    val index = repository.index(channelId, enabled)
                    publish(channelId, index)
                    prefetchChannel(index)
                    for (provider in index.failed.filter { reported.add(it) }) {
                        val text = context.getString(R.string.emotes_load_failed, provider.label)
                        scope.launch { onProblem(text) } // on the scope's own (main) thread, like the caller's other code
                    }
                    val wait = if (index.failed.isEmpty()) REFRESH_MS else RETRY_MS
                    delay(wait)
                    sinceTwitch += wait
                    if (sinceTwitch >= REFRESH_MS) {
                        sinceTwitch = 0L
                        refreshTwitch()
                    }
                }
            }
        }
        refreshTwitch()
    }

    private fun publish(channelId: String, index: EmoteIndex) {
        rooms.put(channelId, index) // before _index: whoever waits for _index can resolve through rooms right away
        _index.value = index
    }

    private suspend fun prefetchChannel(index: EmoteIndex) {
        val channel = index.sets.filter { it.channel }.flatMap { it.emotes }
        val hot = usageStore.hot(channelId ?: return).toHashSet()
        // The static ones this chat uses most are decoded too, so the first lines draw without a flash.
        val hotStatic = channel.filter { !it.animated }.map { EmotePrefetcher.chatUrl(it, chatScale, dark) }.filter { it in hot }
        prefetcher.enqueue(hotStatic.take(DECODE_LIMIT), EmotePrefetcher.Priority.Now, decode = true)
        prefetcher.prefetch(channelEmotes = channel, globalEmotes = index.sets.filter { !it.channel }.flatMap { it.emotes }, dark = dark)
    }

    /**
     * Loads the user's Twitch emotes for this channel again: after following it (its follower emotes become usable),
     * subscribing, or every 30 minutes.
     */
    fun refreshTwitch() {
        val scope = scope ?: return
        val channelId = channelId ?: return
        scope.launch(Dispatchers.Default) {
            val me = session.account?.userId
            val list = if (me == null) emptyList() else catching {
                helix.getUserEmotes(me, channelId)
            }.orElse { e ->
                // e.g. a login from before user:read:emotes was requested; keep what we had (or none)
                _twitch.value ?: emptyList()
            }
            _twitch.value = list
            // This channel's first, then the rest (other channels' and Twitch's global ones).
            prefetcher.prefetch(channelEmotes = emptyList(), twitch = list.filter { it.ownerId == channelId }, dark = dark)
            prefetcher.enqueue(list.filter { it.ownerId != channelId }.map { EmotePrefetcher.chatUrl(it, chatScale, dark) }, EmotePrefetcher.Priority.Later)
            owners.load(list.mapNotNull { it.ownerId })
        }
    }

    /**
     * [event] with 7TV/BTTV/FFZ emote names turned into emote fragments, each message against the emotes of the
     * channel it was sent in (shared chat). Also counts the emotes this chat uses. Thread-safe.
     */
    fun resolve(event: ChatEvent): ChatEvent {
        val resolved = rooms.resolve(event, fallbackRoom = channelId)
        seen(resolved)
        return resolved
    }

    /** A resolved [event] of this channel's chat: counts its emotes, which are then suggested sooner. [resolve] does this too. */
    fun seen(event: ChatEvent) {
        val message = messageOf(event) ?: return
        count(message)
        lately.add(message)
    }

    private fun messageOf(event: ChatEvent): ChatMessage? = when (event) {
        is ChatEvent.Message -> event.message
        is ChatEvent.Notice -> event.userMessage
        else -> null
    }

    private fun count(message: ChatMessage) {
        val room = RoomEmotes.roomOf(message, channelId) ?: return
        val urls = message.fragments.mapNotNull { EmotePrefetcher.chatUrl(it, chatScale, dark) }
        usageStore.seenInChat(room, urls)
    }

    /** The user sent [text]: counts its emotes for Recently / Most used. */
    fun recordSent(text: String) {
        val usable = _catalog.value?.usable ?: return
        usageStore.recordSent(emotesIn(text, usable), channelId)
    }

    /** [emote] was picked from the suggestions (or the picker's search) for [typed]: first next time. */
    fun recordPick(typed: String, emote: Emote) = usageStore.recordPick(typed, emote, channelId)

    fun toggleFavorite(emote: Emote) = usageStore.toggleFavorite(emote)

    /** Everything the info sheet shows about [tap]'s emote. */
    suspend fun describe(tap: EmoteTap): EmoteDetails {
        val room = tap.roomId ?: channelId
        val catalog = _catalog.value
        val tapped = tap.emote
        if (tapped.provider == EmoteProvider.Twitch) {
            val found = findTwitch(tapped.id, room)
            // Not among the user's, the room's or the global ones: Twitch's own emote card.
            val card = if (found == null || (found.ownerId == null && found.type.isEmpty())) cards.card(tapped.id) else null
            val emote = if (card != null) EmoteCards.apply(tapped, card)
            else (found ?: tapped).let { it.copy(animated = tapped.animated || it.animated, urls = tapped.urls) }
            val owner = if (card != null) EmoteCards.owner(card) else emote.ownerId?.let { owners.get(it) }
            return EmoteDetails(
                emote = emote,
                scope = when {
                    emote.ownerId != null -> EmoteDetails.Scope.Channel
                    emote.type.isNotEmpty() -> EmoteDetails.Scope.Global
                    else -> EmoteDetails.Scope.Unknown
                },
                owner = owner,
                usableHere = if (session.account == null || catalog == null) null else catalog.twitch.any { it.id == tapped.id },
                pageUrl = owner?.let { twitchChannelUrl(it.login) },
            )
        }
        val index = if (room == null) _index.value else rooms.load(room)
        val where = when {
            index.sets.any { s -> s.channel && s.emotes.any { it.key == tapped.key } } -> EmoteDetails.Scope.Channel
            index.sets.any { s -> !s.channel && s.emotes.any { it.key == tapped.key } } -> EmoteDetails.Scope.Global
            else -> EmoteDetails.Scope.Unknown
        }
        return EmoteDetails(
            emote = tapped,
            scope = where,
            owner = if (where == EmoteDetails.Scope.Channel && room != null) owners.get(room) else null,
            usableHere = catalog?.isUsable(tapped) ?: (_index.value[tapped.name]?.key == tapped.key),
            pageUrl = EmoteDetails.pageUrl(tapped),
        )
    }

    /** A Twitch emote by ID among the user's, the room's own and Twitch's global ones (the last two loaded once). */
    private suspend fun findTwitch(id: String, room: String?): Emote? {
        _twitch.value?.firstOrNull { it.id == id }?.let { return it }
        if (session.account == null) return null
        return twitchLock.withLock {
            val roomEmotes = room?.let { r ->
                roomTwitch[r] ?: runCatching { helix.getChannelEmotes(r) }.getOrNull()?.also { roomTwitch[r] = it }
            }
            roomEmotes?.firstOrNull { it.id == id }?.let { return@withLock it }
            val globals = twitchGlobals ?: runCatching { helix.getGlobalEmotes() }.getOrNull()?.also { twitchGlobals = it }
            globals?.firstOrNull { it.id == id }
        }
    }

    internal companion object {
        private const val REFRESH_MS = 30 * 60_000L
        /** After a failed load: a little longer than the repository waits before it asks that provider again (2 min). */
        const val RETRY_MS = 2 * 60_000L + 5_000L
        /** Static emotes decoded into memory when a channel opens. */
        private const val DECODE_LIMIT = 30
    }
}

/** What the emote info sheet shows. [usableHere] is null when it can't be known (not logged in). */
data class EmoteDetails(
    val emote: Emote,
    val scope: Scope,
    /** Twitch emotes: the channel that owns it; third-party channel emotes: the channel that added it. */
    val owner: User?,
    val usableHere: Boolean?,
    val pageUrl: String?,
) {
    enum class Scope { Channel, Global, Unknown }

    companion object {
        /** The emote's page on its service's site. */
        fun pageUrl(emote: Emote): String? = when (emote.provider) {
            EmoteProvider.SevenTv -> "https://7tv.app/emotes/${emote.id}"
            EmoteProvider.Bttv -> "https://betterttv.com/emotes/${emote.id}"
            EmoteProvider.Ffz -> "https://www.frankerfacez.com/emoticon/${emote.id}"
            EmoteProvider.Twitch -> null
        }
    }
}
