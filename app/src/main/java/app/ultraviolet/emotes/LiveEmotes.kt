package app.ultraviolet.emotes

import androidx.annotation.PluralsRes
import app.ultraviolet.R
import app.ultraviolet.debug.DebugLog
import app.ultraviolet.language.AppTexts
import app.ultraviolet.settings.SettingsStore
import app.ultraviolet.twitch.LruMap
import app.ultraviolet.twitch.catching
import app.ultraviolet.twitch.chat.ChatEvent
import app.ultraviolet.twitch.chat.NoticeCategory
import app.ultraviolet.twitch.chat.NoticeInfo
import app.ultraviolet.twitch.emotes.Emote
import app.ultraviolet.twitch.emotes.EmoteIndex
import app.ultraviolet.twitch.emotes.EmoteProvider
import app.ultraviolet.twitch.emotes.EmoteRepository
import app.ultraviolet.twitch.emotes.EmoteSet
import app.ultraviolet.twitch.emotes.RoomEmotes
import app.ultraviolet.twitch.emotes.SevenTvEmotes
import app.ultraviolet.twitch.emotes.SevenTvEvent
import app.ultraviolet.twitch.emotes.SevenTvEventApi
import app.ultraviolet.twitch.emotes.StvSubscription
import app.ultraviolet.twitch.emotes.changed
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import java.time.Instant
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
    private val repository: EmoteRepository,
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

    /** Keeps [roomId]'s 7TV emotes live (and BTTV's personal emotes coming) while collected; emits what changed, for chat. */
    fun follow(roomId: String): Flow<ChatEvent> = merge(
        settings.emoteProviders
            .map { EmoteProvider.SevenTv in it }
            .distinctUntilChanged()
            .flatMapLatest { on -> if (on && roomId.isNotBlank()) followOn(roomId) else emptyFlow() },
        bttv.follow(roomId),
    )

    private fun followOn(roomId: String): Flow<ChatEvent> = channelFlow {
        // The chat being opened loads these emotes as well: through the repository both share one download, which
        // also tells sevenTv the channel's set.
        val first = catching {
            repository.index(roomId, setOf(EmoteProvider.SevenTv))
            sevenTv.channelRef(roomId)
        }
        // Null without a 7TV account (or 7TV unreachable): personal emotes still come with the channel's context.
        val ref = MutableStateFlow(first.getOrNull())
        synchronized(lock) { following++ }
        try {
            coroutineScope {
                if (first.isFailure) launch { untilAnswered { sevenTv.channelRef(roomId) }?.let { ref.value = it } }
                var switch: Job? = null
                ref.flatMapLatest { r ->
                    api.subscribe(
                        listOfNotNull(r?.emoteSetId?.let(StvSubscription::emoteSet), r?.userId?.let(StvSubscription::user)) +
                            StvSubscription.channel(roomId),
                    )
                }.collect { event ->
                    val known = ref.value
                    if (event !is SevenTvEvent.ActiveSetSwitched) {
                        handle(roomId, known?.emoteSetId, event)?.let { send(it) }
                    } else if (known?.userId != null && event.stvUserId == known.userId && event.newSetId != known.emoteSetId) {
                        DebugLog.log(TAG, "A channel switched its active 7TV set")
                        sevenTv.switched(roomId, event.newSetId)
                        ref.value = known.copy(emoteSetId = event.newSetId) // re-subscribes to the new set
                        send(notice(roomId, AppTexts.get(R.string.stv_other_set)))
                        switch?.cancel()
                        // The old set's emotes stay until the new one's are here.
                        switch = launch { untilAnswered { sevenTv.emoteSet(event.newSetId) }?.let { showSet(roomId, it) } }
                    }
                }
            }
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

    /** What [ask] answers, asked again a few times while 7TV can't be reached; null when it never could. */
    private suspend fun <T : Any> untilAnswered(ask: suspend () -> T?): T? {
        for (wait in RETRIES_MS) {
            val answer = catching { ask() }
            if (answer.isSuccess) return answer.getOrNull()
            delay(wait)
        }
        return catching { ask() }.getOrNull()
    }

    /** [emotes] in place of all of [roomId]'s own 7TV emotes. */
    private fun showSet(roomId: String, emotes: List<Emote>) {
        rooms.applyLive(roomId, EmoteProvider.SevenTv, emotes, channelSet(roomId).map { it.id })
    }

    /** [roomId]'s own 7TV emotes, as loaded. */
    private fun channelSet(roomId: String): List<Emote> =
        rooms.loadedIndex(roomId)?.sets?.firstOrNull { it.channel && it.provider == EmoteProvider.SevenTv }?.emotes.orEmpty()

    /** Any event but a switch of the channel's active set ([setId]); a change of that set as a line for chat. */
    private fun handle(roomId: String, setId: String?, event: SevenTvEvent): ChatEvent? {
        when (event) {
            is SevenTvEvent.EmoteSetChanged ->
                if (event.setId == setId) {
                    val before = channelSet(roomId)
                    if (rooms.applyLive(roomId, EmoteProvider.SevenTv, event.added, event.removed, event.renamed)) {
                        DebugLog.log(TAG, "Channel set changed live: +${event.added.size} −${event.removed.size} renamed ${event.renamed.size}")
                        return changeText(event, before)?.let { notice(roomId, it) }
                    }
                } else {
                    personal.setChanged(event)
                }
            is SevenTvEvent.EmoteSetCreated -> personal.setCreated(event.setId)
            is SevenTvEvent.Entitlement ->
                if (event.kind == "EMOTE_SET") personal.entitle(event.twitchUserId, event.refId, event.granted) else cosmetics.handle(event)
            is SevenTvEvent.CosmeticCreated -> cosmetics.handle(event)
            is SevenTvEvent.ActiveSetSwitched -> Unit
        }
        return null
    }

    private fun notice(roomId: String, text: String): ChatEvent.Notice {
        val at = Instant.now().toString()
        return ChatEvent.Notice("7tv-$roomId-$at", "emotes", text, null, NoticeInfo(NoticeCategory.EMOTES, channelId = roomId, timestamp = at))
    }

    private companion object {
        const val TAG = "7tv"
        val RETRIES_MS = longArrayOf(5_000, 30_000, 120_000)

        /** "Someone added the 7TV emote X"; [before]: the set's emotes until now, for the names of removed ones. */
        fun changeText(e: SevenTvEvent.EmoteSetChanged, before: List<Emote>): String? {
            val who = e.actor?.ifBlank { null } ?: AppTexts.get(R.string.stv_the_channel)
            fun line(@PluralsRes text: Int, names: List<String>): String? =
                if (names.isEmpty()) null
                else AppTexts.count(text, names.size, names.size, names.take(NAMED).joinToString(", ") + if (names.size > NAMED) "…" else "", who)
            return listOfNotNull(
                line(R.plurals.stv_added, e.added.map { it.name }),
                line(R.plurals.stv_removed, e.removed.mapNotNull { id -> before.firstOrNull { it.id == id }?.name }),
                line(R.plurals.stv_renamed, e.renamed.map { it.name }),
            ).joinToString("; ").ifEmpty { null }
        }

        private const val NAMED = 5
    }
}

/** Personal 7TV sets seen in open chats and who has them (bounded; thread-safe). */
internal class PersonalEmotes(maxSets: Int = 400, maxUsers: Int = 4_000) {
    private val lock = Any()
    private val sets = LruMap<String, List<Emote>>(maxSets)
    private val users = LruMap<String, Set<String>>(maxUsers)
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
        sets[e.setId] = sets[e.setId].orEmpty().changed(e.added, e.removed, e.renamed)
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
