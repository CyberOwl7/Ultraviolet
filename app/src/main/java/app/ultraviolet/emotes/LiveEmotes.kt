package app.ultraviolet.emotes

import app.ultraviolet.debug.DebugLog
import app.ultraviolet.settings.SettingsStore
import app.ultraviolet.twitch.catching
import app.ultraviolet.twitch.emotes.Emote
import app.ultraviolet.twitch.emotes.EmoteIndex
import app.ultraviolet.twitch.emotes.EmoteProvider
import app.ultraviolet.twitch.emotes.EmoteSet
import app.ultraviolet.twitch.emotes.RoomEmotes
import app.ultraviolet.twitch.emotes.SevenTvChannelRef
import app.ultraviolet.twitch.emotes.SevenTvEmotes
import app.ultraviolet.twitch.emotes.SevenTvEvent
import app.ultraviolet.twitch.emotes.SevenTvEventApi
import app.ultraviolet.twitch.emotes.StvSubscription
import app.ultraviolet.twitch.orElse
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 7TV's live side, over one EventAPI connection ([SevenTvEventApi]) while chats are open:
 *
 * - **Live emote sets**: when a channel adds, removes or renames a 7TV emote (or switches its active set), its loaded
 *   emotes in [RoomEmotes] change at once, for new messages (and the emote picker of the channel screen).
 * - **Personal emotes**: 7TV subscribers' own emote sets, which 7TV announces for the people chatting in a channel
 *   (an `EMOTE_SET` entitlement plus the set's emotes). They are matched only in that person's own messages
 *   ([RoomEmotes.personal]); nobody else's words turn into them. BTTV's personal emotes ([BttvPersonalEmotes],
 *   BTTV's own socket, following the BTTV switch) are matched the same way.
 * - **Paints and badges**: the same channel context brings 7TV cosmetics and who has them; they go to
 *   [ChatCosmetics] (drawn by the chat lines).
 *
 * Follows Settings › 7TV: switched off, nothing connects.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@Singleton
class LiveEmotes @Inject constructor(
    private val api: SevenTvEventApi,
    private val sevenTv: SevenTvEmotes,
    private val rooms: RoomEmotes,
    private val settings: SettingsStore,
    private val cosmetics: ChatCosmetics,
    private val bttv: BttvPersonalEmotes,
) {
    private val personal = PersonalEmotes()
    private var following = 0
    private val lock = Any()

    init {
        // 7TV's and BTTV's personal emotes of a message's author.
        rooms.personal = { userId -> mergePersonal(personal.index(userId), bttv.index(userId)) }
    }

    /** Keeps [roomId]'s 7TV emotes live (and BTTV's personal emotes coming) while collected (emits nothing). */
    fun follow(roomId: String): Flow<Nothing> = merge(
        settings.emoteProviders
            .map { EmoteProvider.SevenTv in it }
            .distinctUntilChanged()
            .flatMapLatest { on -> if (on && roomId.isNotBlank()) followOn(roomId) else emptyFlow() },
        bttv.follow(roomId),
    )

    private fun followOn(roomId: String): Flow<Nothing> = flow {
        val ref = catching {
            sevenTv.channelRef(roomId)
        }.orElse { _ ->
            null // no 7TV account (or 7TV unreachable): personal emotes still come with the channel's context
        }
        val set = MutableStateFlow(ref?.emoteSetId)
        synchronized(lock) { following++ }
        try {
            set.flatMapLatest { setId ->
                api.subscribe(
                    listOfNotNull(setId?.let(StvSubscription::emoteSet), ref?.userId?.let(StvSubscription::user)) +
                        StvSubscription.channel(roomId),
                )
            }.collect { handle(roomId, ref, set, it) }
        } finally {
            val none = synchronized(lock) { --following == 0 }
            if (none) {
                // Nobody's chat is open: forget everyone's personal sets and cosmetics (the socket closes too, and a
                // new one sends the cosmetics again).
                personal.clear()
                cosmetics.clear()
            }
        }
    }

    private suspend fun handle(roomId: String, ref: SevenTvChannelRef?, set: MutableStateFlow<String?>, event: SevenTvEvent) {
        when (event) {
            is SevenTvEvent.EmoteSetChanged ->
                if (event.setId == set.value) {
                    if (rooms.applyLive(roomId, EmoteProvider.SevenTv, event.added, event.removed, event.renamed)) {
                        DebugLog.log(TAG, "Channel set changed live: +${event.added.size} −${event.removed.size} renamed ${event.renamed.size}")
                    }
                } else {
                    personal.setChanged(event)
                }
            is SevenTvEvent.EmoteSetCreated -> personal.setCreated(event.setId)
            is SevenTvEvent.Entitlement ->
                if (event.kind == "EMOTE_SET") personal.entitle(event.twitchUserId, event.refId, event.granted) else cosmetics.handle(event)
            is SevenTvEvent.CosmeticCreated -> cosmetics.handle(event)
            is SevenTvEvent.ActiveSetSwitched -> if (ref?.userId != null && event.stvUserId == ref.userId && event.newSetId != set.value) {
                DebugLog.log(TAG, "A channel switched its active 7TV set")
                val emotes = runCatching { sevenTv.emoteSet(event.newSetId) }.getOrDefault(emptyList())
                val old = rooms.loadedIndex(roomId)?.sets?.firstOrNull { it.channel && it.provider == EmoteProvider.SevenTv }?.emotes.orEmpty()
                rooms.applyLive(roomId, EmoteProvider.SevenTv, emotes, old.map { it.id })
                set.value = event.newSetId // re-subscribes to the new set
            }
        }
    }

    private companion object {
        const val TAG = "7tv"
    }
}

/** Personal 7TV sets seen in open chats and who has them (bounded; thread-safe). */
internal class PersonalEmotes(private val maxSets: Int = 400, private val maxUsers: Int = 4_000) {
    private val lock = Any()
    private val sets = object : LinkedHashMap<String, List<Emote>>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, List<Emote>>?) = size > maxSets
    }
    private val users = object : LinkedHashMap<String, Set<String>>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Set<String>>?) = size > maxUsers
    }
    private val indexes = HashMap<String, EmoteIndex>()

    /** The personal emotes of Twitch user [userId], or null when they have none (that we know of). */
    fun index(userId: String): EmoteIndex? = synchronized(lock) {
        if (userId.isEmpty()) return null
        indexes[userId]?.let { return it }
        val ids = users[userId] ?: return null
        val emotes = ids.flatMap { sets[it].orEmpty() }.distinctBy { it.name }
        if (emotes.isEmpty()) return null
        EmoteIndex(listOf(EmoteSet(EmoteProvider.SevenTv, channel = true, emotes = emotes))).also { indexes[userId] = it }
    }

    fun setCreated(setId: String) = synchronized(lock) {
        if (setId !in sets) sets[setId] = emptyList()
    }

    fun setChanged(e: SevenTvEvent.EmoteSetChanged) = synchronized(lock) {
        val drop = e.removed.toHashSet() + e.renamed.map { it.id }
        val kept = sets[e.setId].orEmpty().filter { it.id !in drop }
        val ids = kept.mapTo(HashSet()) { it.id }
        sets[e.setId] = kept + (e.renamed + e.added).filter { ids.add(it.id) }
        indexes.clear()
    }

    fun entitle(userId: String, setId: String, granted: Boolean) = synchronized(lock) {
        val now = users[userId].orEmpty()
        val next = if (granted) now + setId else now - setId
        if (next.isEmpty()) users.remove(userId) else users[userId] = next
        indexes.remove(userId)
    }

    fun clear() = synchronized(lock) {
        sets.clear()
        users.clear()
        indexes.clear()
    }
}
