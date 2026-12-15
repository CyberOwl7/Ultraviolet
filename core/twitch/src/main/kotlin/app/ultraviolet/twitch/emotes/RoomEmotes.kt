package app.ultraviolet.twitch.emotes

import app.ultraviolet.twitch.catching
import app.ultraviolet.twitch.chat.ChatEvent
import app.ultraviolet.twitch.chat.ChatMessage
import app.ultraviolet.twitch.chat.Fragment
import app.ultraviolet.twitch.orElse
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Third-party (7TV/BTTV/FFZ) emotes per chat room, for chats that show messages from more than one channel.
 *
 * A 7TV/BTTV/FFZ emote only exists in the channel that added it, so a message's words are matched against the
 * emotes of the channel the message was **sent in** ([roomOf]: Shared Chat's `source_broadcaster_user_id`, else
 * the message's own channel), never against the channel being watched. Until a room's emotes are loaded, its
 * messages get global emotes only: a word in one channel never turns into another channel's emote.
 *
 * Rooms load on demand (the first message from a room starts it, or call [load]) through [EmoteRepository], so
 * their sets are cached and shared; the [maxRooms] most recently used indexes are kept. Thread-safe; [resolve] never
 * suspends, so it can run in a chat collector.
 *
 * ```
 * rooms.resolve(event)                 // each message against its own room
 * rooms.index(roomId)["KEKW"]           // one word in one room (null = not an emote there)
 * rooms.loaded.collect { ... }          // re-resolve or redraw when a room finished loading
 * ```
 */
class RoomEmotes(
    private val repository: EmoteRepository,
    private val scope: CoroutineScope,
    private val maxRooms: Int = 12,
) {
    private val lock = Any()
    private val rooms = LinkedHashMap<String, EmoteIndex>(16, 0.75f, true) // access order: eldest = least recently used
    private val loading = HashSet<String>()
    private var enabled: Set<EmoteProvider> = EmoteProvider.entries.filter { it != EmoteProvider.Twitch }.toSet()
    private var generation = 0
    @Volatile private var globals: EmoteIndex = EmoteIndex.Empty
    private var globalsLoading = false

    private val _loaded = MutableStateFlow(0)
    /** Counts up whenever a room's (or the global) emotes finished loading or the providers changed. */
    val loaded: StateFlow<Int> = _loaded.asStateFlow()

    private val _changed = MutableSharedFlow<String>(extraBufferCapacity = 16, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    /** Room IDs whose loaded emotes changed live (7TV EventAPI), for screens that keep their own copy. */
    val changed: SharedFlow<String> = _changed

    /**
     * Personal emotes (7TV) of a chatter by Twitch user ID, or null: matched in that chatter's own messages before
     * the room's emotes. Set by whoever follows 7TV's EventAPI.
     */
    @Volatile var personal: ((userId: String) -> EmoteIndex?)? = null

    /** The providers turned on in Settings; a change drops every loaded room (they reload on demand). */
    fun setEnabled(providers: Set<EmoteProvider>) {
        synchronized(lock) {
            if (providers == enabled) return
            enabled = providers
            generation++
            rooms.clear()
            loading.clear()
            globals = EmoteIndex.Empty
            globalsLoading = false
        }
        _loaded.update { it + 1 }
    }

    /**
     * The emotes usable in [roomId]: its own and the global ones once loaded; until then the global ones only, and a
     * load starts in the background. Null room = globals only.
     */
    fun index(roomId: String?): EmoteIndex {
        if (roomId.isNullOrEmpty()) return globalsOrLoad()
        synchronized(lock) { rooms[roomId] }?.let { return it }
        startLoad(roomId)
        return globalsOrLoad()
    }

    /** True when [roomId]'s own emotes are loaded (not just the global ones). */
    fun isLoaded(roomId: String): Boolean = synchronized(lock) { rooms.containsKey(roomId) }

    /** [roomId]'s loaded index, or null (no load is started). */
    fun loadedIndex(roomId: String): EmoteIndex? = synchronized(lock) { rooms[roomId] }

    /**
     * A live change to [roomId]'s [provider] channel set (7TV's EventAPI): applied to the loaded index; false when the
     * room isn't loaded or the provider is switched off (the next load fetches the set as it is then).
     */
    fun applyLive(roomId: String, provider: EmoteProvider, added: List<Emote>, removedIds: Collection<String>, renamed: List<Emote> = emptyList()): Boolean {
        synchronized(lock) {
            if (provider !in enabled) return false
            val index = rooms[roomId] ?: return false
            rooms[roomId] = index.withChannelChanges(provider, added, removedIds, renamed)
        }
        _loaded.update { it + 1 }
        _changed.tryEmit(roomId)
        return true
    }

    /** Loads [roomId]'s emotes (the repository re-fetches only what is stale) and waits for them. */
    suspend fun load(roomId: String): EmoteIndex {
        val (providers, gen) = synchronized(lock) { enabled to generation }
        val index = repository.index(roomId, providers)
        put(roomId, index, gen)
        return index
    }

    /** Puts an index that was loaded elsewhere (the watched channel's, see ChatEmotes) for [roomId]. */
    fun put(roomId: String, index: EmoteIndex) = put(roomId, index, synchronized(lock) { generation })

    private fun put(roomId: String, index: EmoteIndex, gen: Int) {
        synchronized(lock) {
            if (gen != generation) return // providers changed meanwhile: this index is out of date
            rooms[roomId] = index
            while (rooms.size > maxRooms) rooms.remove(rooms.keys.first())
            if (globals.isEmpty) globals = EmoteIndex(index.sets.filter { !it.channel })
        }
        _loaded.update { it + 1 }
    }

    /** [event]'s message(s) with emote names turned into emotes of the room each was sent in. */
    fun resolve(event: ChatEvent, fallbackRoom: String? = null): ChatEvent = when {
        event is ChatEvent.Message -> {
            val resolved = resolve(event.message, fallbackRoom)
            if (resolved === event.message) event else event.copy(message = resolved)
        }
        event is ChatEvent.Notice && event.userMessage != null -> {
            val resolved = resolve(event.userMessage, fallbackRoom)
            if (resolved === event.userMessage) event else event.copy(userMessage = resolved)
        }
        else -> event
    }

    fun resolve(message: ChatMessage, fallbackRoom: String? = null): ChatMessage {
        val own = personal?.invoke(message.userId)?.takeUnless { it.isEmpty }
        val first = own?.resolve(message) ?: message
        return index(roomOf(message, fallbackRoom)).resolve(first)
    }

    /** [fragments] resolved against [roomId]'s emotes. */
    fun resolve(fragments: List<Fragment>, roomId: String?): List<Fragment> = index(roomId).resolve(fragments)

    private fun globalsOrLoad(): EmoteIndex {
        val current = globals
        if (current.isEmpty) {
            val (providers, gen) = synchronized(lock) {
                if (globalsLoading) return current
                globalsLoading = true
                enabled to generation
            }
            scope.launch {
                val index = loadOrNull { repository.index(null, providers) }
                synchronized(lock) {
                    globalsLoading = false
                    if (gen == generation && index != null) globals = index
                }
                if (index != null) _loaded.update { it + 1 }
            }
        }
        return current
    }

    private fun startLoad(roomId: String) {
        val (providers, gen) = synchronized(lock) {
            if (!loading.add(roomId)) return
            enabled to generation
        }
        scope.launch {
            val index = loadOrNull { repository.index(roomId, providers) }
            synchronized(lock) { loading.remove(roomId) }
            if (index != null) put(roomId, index, gen)
        }
    }

    private suspend fun loadOrNull(block: suspend () -> EmoteIndex): EmoteIndex? = catching {
        block()
    }.orElse { _ ->
        null // the repository already swallows provider errors; anything else just means "try on the next message"
    }

    companion object {
        /**
         * The channel whose emotes apply to [message]: in Shared Chat (and in a chat that mixes several channels)
         * the channel it was sent in, else its own channel; [fallback] when the message names none.
         */
        fun roomOf(message: ChatMessage, fallback: String? = null): String? =
            message.sourceChannelId?.takeIf { it.isNotEmpty() } ?: message.channelId.takeIf { it.isNotEmpty() } ?: fallback
    }
}
