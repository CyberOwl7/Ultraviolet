package app.ultraviolet.multi

import android.content.Context
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import app.ultraviolet.channels.StoredList
import app.ultraviolet.playback.Ear
import app.ultraviolet.storage.guardedDataStore
import app.ultraviolet.twitch.playback.StreamLineUp
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.serialization.Serializable
import javax.inject.Inject
import javax.inject.Singleton

private val Context.multiView by guardedDataStore("multi_view")

/** How the streams of the multi-view share the screen. */
enum class MultiLayout {
    /** Equal tiles: one, two side by side (stacked in portrait), or a 2×2 grid. */
    Grid,
    /** The first stream large, the others in a strip next to (landscape) or under (portrait) it. */
    Focus,
    /** All in one column (portrait) or row (landscape), each 16:9. */
    Stack,
}

/** The multi-view's channels, in their order on screen, and how they're shown. (Saved whole in a [MultiGroup].) */
@Serializable
data class MultiViewSetup(
    val logins: List<String> = emptyList(),
    val layout: MultiLayout = MultiLayout.Grid,
    /**
     * Which of [logins] is heard first: the one tapped last, whose chat the multi-chat writes to by default; -1 when
     * every stream is muted.
     */
    val audio: Int = 0,
    /** Other streams heard along with [audio]'s (the rest are muted). */
    val alsoHeard: Set<String> = emptySet(),
    /** The ear each stream plays in, where it isn't both. Kept while it's muted, for when it's heard again. */
    val ears: Map<String, Ear> = emptyMap(),
    /** The streams show the same event and are held at the same moment (StreamLineUp). */
    val linedUp: Boolean = false,
    /** How much later than the others a stream is held, in ms, for one that shows the event earlier (negative: later). */
    val delays: Map<String, Long> = emptyMap(),
) {
    /** The streams heard now: [audio]'s first. */
    val heard: Set<String> get() = (listOfNotNull(logins.getOrNull(audio)) + logins.filter { it in alsoHeard }).toSet()

    fun ear(login: String): Ear = ears[login] ?: Ear.Both
}

/** Streams that are watched together now and then, saved under a [name] with everything about how they are shown. */
@Serializable
data class MultiGroup(val name: String, val setup: MultiViewSetup)

/** The channels picked for watching together, kept on the phone across launches. At most [MAX] at once. */
@Singleton
class MultiStreams @Inject constructor(@ApplicationContext private val context: Context) {
    private val loginsKey = stringPreferencesKey("logins")
    private val layoutKey = stringPreferencesKey("layout")
    private val audioKey = intPreferencesKey("audio")
    private val alsoHeardKey = stringPreferencesKey("also_heard")
    private val earsKey = stringPreferencesKey("ears")
    private val linedUpKey = booleanPreferencesKey("lined_up")
    private val delaysKey = stringPreferencesKey("delays")
    private val groupList = StoredList(context.multiView, "groups", MultiGroup.serializer())

    /** The multi-view screen is open and its tiles play (they don't go through NowPlaying). Not stored. */
    val playing = MutableStateFlow(false)

    /** The channels whose tiles play now (empty while they are paused or stopped): each is one the user watches. */
    val playingLogins = MutableStateFlow<Set<String>>(emptySet())

    /** The multi-view notification's Stop (MultiViewService): its view model stops the streams. Not stored. */
    val stopRequests = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

    val setup: Flow<MultiViewSetup> = context.multiView.data.map { read(it) }.distinctUntilChanged()

    private fun read(p: Preferences): MultiViewSetup {
        val logins = p[loginsKey].orEmpty().split(',').filter { it.isNotBlank() }
        return MultiViewSetup(
            logins = logins,
            layout = p[layoutKey]?.let { runCatching { MultiLayout.valueOf(it) }.getOrNull() } ?: MultiLayout.Grid,
            // -1: every stream muted.
            audio = (p[audioKey] ?: 0).let { if (it < 0) -1 else it.coerceIn(0, (logins.size - 1).coerceAtLeast(0)) },
            alsoHeard = p[alsoHeardKey].orEmpty().split(',').filter { it in logins }.toSet(),
            ears = parseEars(p[earsKey]).filterKeys { it in logins },
            linedUp = p[linedUpKey] ?: false,
            delays = parseDelays(p[delaysKey]).filterKeys { it in logins },
        )
    }

    suspend fun current(): MultiViewSetup = setup.first()

    /** Adds [login] (at the end) unless it's there or the view is full; returns whether it is in the view now. */
    suspend fun add(login: String): Boolean {
        val name = login.trim().lowercase().removePrefix("@")
        if (!VALID.matches(name)) return false
        var added = false
        edit { s ->
            when {
                name in s.logins -> { added = true; s }
                s.logins.size >= MAX -> s
                else -> { added = true; s.copy(logins = s.logins + name, audio = if (s.logins.isEmpty()) 0 else s.audio) }
            }
        }
        return added
    }

    suspend fun remove(login: String) = edit { s ->
        val index = s.logins.indexOf(login)
        if (index < 0) return@edit s
        // The first heard going: another heard one takes its place, else the first stream (as before mixing).
        val kept = if (s.audio == index && s.alsoHeard.isNotEmpty()) withHeard(s, login, false) else s
        val list = s.logins - login
        val heard = kept.logins.getOrNull(kept.audio)
        val audio = when {
            heard == null -> -1
            heard == login -> 0
            else -> list.indexOf(heard)
        }
        s.copy(logins = list, audio = audio, alsoHeard = kept.alsoHeard - login, ears = s.ears - login, delays = s.delays - login)
    }

    /** Moves [login] to [to] (0 = first, which is the large one in the Focus layout); its audio follows it. */
    suspend fun move(login: String, to: Int) = edit { s ->
        val from = s.logins.indexOf(login)
        if (from < 0) return@edit s
        val target = to.coerceIn(0, s.logins.lastIndex)
        val heard = s.logins.getOrNull(s.audio)
        val list = s.logins.toMutableList().apply { removeAt(from); add(target, login) }
        s.copy(logins = list, audio = if (heard == null) -1 else list.indexOf(heard))
    }

    suspend fun setLayout(layout: MultiLayout) = edit { it.copy(layout = layout) }

    /** [old]'s tile shows [new] instead (a raid followed), in its place, heard and in its ear as it was. */
    suspend fun replace(old: String, new: String) = edit { s -> withReplaced(s, old, new.trim().lowercase()) }

    /** Only [login] is heard. */
    suspend fun setAudio(login: String) = edit { s -> s.copy(audio = s.logins.indexOf(login).coerceAtLeast(0), alsoHeard = emptySet()) }

    /** [login] heard along with the others, or muted ([on] false), leaving the rest as they are. */
    suspend fun setHeard(login: String, on: Boolean) = edit { s -> withHeard(s, login, on) }

    /** [login] plays in [ear] (and is heard, if it was muted). */
    suspend fun setEar(login: String, ear: Ear) = edit { s ->
        if (login !in s.logins) return@edit s
        withHeard(s, login, true).copy(ears = if (ear == Ear.Both) s.ears - login else s.ears + (login to ear))
    }

    /** Two or more heard: the first to the left ear, the second to the right (more alternate); again: both ears. */
    suspend fun splitEars() = edit(::withEarsSplit)

    suspend fun clear() = edit { MultiViewSetup(layout = it.layout) }

    /** Back to a fresh multi-view (no streams, the default layout); returns what it was, for an undo ([restore]). */
    suspend fun reset(): MultiViewSetup {
        var before = MultiViewSetup()
        edit { before = it; MultiViewSetup() }
        return before
    }

    suspend fun restore(setup: MultiViewSetup) = edit { setup }

    /** Holds the streams at the same moment of the event they show, or lets each play as close to live as it can. */
    suspend fun setLinedUp(on: Boolean) = edit { it.copy(linedUp = on) }

    /** [login] plays [byMs] later (negative: earlier) against the others. */
    suspend fun nudge(login: String, byMs: Long) = edit { s ->
        if (login in s.logins) s.copy(delays = StreamLineUp.nudged(s.delays, login, byMs)) else s
    }

    /** The saved groups, the one saved or opened last first. */
    val groups: Flow<List<MultiGroup>> = groupList.items.map { list -> list.mapNotNull(::usable) }

    /** Saves what is shown now as [name]; a group of that name is replaced. */
    suspend fun saveGroup(name: String) {
        val setup = current()
        if (setup.logins.isNotEmpty() && name.isNotBlank()) groupList.edit { withGroup(it, MultiGroup(name.trim().take(MAX_NAME), setup)) }
    }

    suspend fun deleteGroup(name: String) = groupList.edit { list -> list.filterNot { it.name.equals(name, ignoreCase = true) } }

    /** Puts [group] back (one just deleted). */
    suspend fun restoreGroup(group: MultiGroup) = groupList.edit { withGroup(it, group) }

    /** Shows [group] instead of what is there; returns what that was, for an undo ([restore]). */
    suspend fun openGroup(group: MultiGroup): MultiViewSetup {
        var before = MultiViewSetup()
        edit { before = it; group.setup }
        groupList.edit { withGroup(it, group) }
        return before
    }

    private suspend fun edit(change: (MultiViewSetup) -> MultiViewSetup) {
        context.multiView.edit {
            // Read in the same transaction as the write: of two changes at once (two quick taps, a raid followed
            // while a tile is added), the second starts from the first's result instead of undoing it.
            val next = change(read(it))
            it[loginsKey] = next.logins.joinToString(",")
            it[layoutKey] = next.layout.name
            it[audioKey] = next.audio
            it[alsoHeardKey] = next.alsoHeard.joinToString(",")
            it[linedUpKey] = next.linedUp
            it[delaysKey] = next.delays.entries.joinToString(",") { (login, ms) -> "$login:$ms" }
            it[earsKey] = next.ears.entries.joinToString(",") { (login, ear) -> "$login:${ear.name}" }
        }
    }

    companion object {
        const val MAX = 4
        const val MAX_GROUPS = 50
        const val MAX_NAME = 40

        internal fun withGroup(groups: List<MultiGroup>, group: MultiGroup): List<MultiGroup> =
            (listOf(group) + groups.filterNot { it.name.equals(group.name, ignoreCase = true) }).take(MAX_GROUPS)

        /** A saved group as it can be shown (a backup may hold anything); null: no channels in it. */
        internal fun usable(group: MultiGroup): MultiGroup? {
            val s = group.setup
            val logins = s.logins.filter(VALID::matches).distinct().take(MAX)
            if (logins.isEmpty()) return null
            if (logins == s.logins && s.audio in -1..logins.lastIndex) return group
            return group.copy(setup = s.copy(logins = logins, audio = s.audio.coerceIn(-1, logins.lastIndex)))
        }

        /** [s] with [login] heard or not; muting the first heard hands that place to another heard one. */
        internal fun withHeard(s: MultiViewSetup, login: String, on: Boolean): MultiViewSetup {
            val index = s.logins.indexOf(login)
            if (index < 0) return s
            val first = s.logins.getOrNull(s.audio)
            return when {
                on && login == first -> s
                on && first == null -> s.copy(audio = index, alsoHeard = s.alsoHeard - login)
                on -> s.copy(alsoHeard = s.alsoHeard + login)
                login != first -> s.copy(alsoHeard = s.alsoHeard - login)
                // The first heard muted: another heard one takes its place; with none left, all are muted.
                else -> {
                    val next = s.logins.firstOrNull { it in s.alsoHeard }
                    if (next == null) s.copy(alsoHeard = emptySet(), audio = -1)
                    else s.copy(audio = s.logins.indexOf(next), alsoHeard = s.alsoHeard - next)
                }
            }
        }

        /**
         * [s] with [new] in [old]'s place, keeping whether it was heard and its ear. When [new] is already in the
         * view, [old] just goes, so no channel shows twice; [new] is heard then if [old] was the only one heard.
         */
        internal fun withReplaced(s: MultiViewSetup, old: String, new: String): MultiViewSetup {
            val index = s.logins.indexOf(old)
            if (index < 0 || old == new || !VALID.matches(new)) return s
            if (new in s.logins) {
                val list = s.logins - old
                val heard = s.logins.getOrNull(s.audio)?.takeIf { it != old }
                    ?: s.logins.firstOrNull { it in s.alsoHeard && it != old }
                    // Only the raider was heard: the sound goes on with the channel it raided.
                    ?: new.takeIf { old in s.heard }
                return s.copy(
                    logins = list,
                    audio = heard?.let { list.indexOf(it) } ?: -1,
                    alsoHeard = s.alsoHeard - old - (heard ?: ""),
                    ears = s.ears - old,
                    delays = s.delays - old,
                )
            }
            val list = s.logins.toMutableList().apply { set(index, new) }
            return s.copy(
                logins = list,
                alsoHeard = if (old in s.alsoHeard) s.alsoHeard - old + new else s.alsoHeard,
                ears = s.ears[old]?.let { s.ears - old + (new to it) } ?: s.ears,
                delays = s.delays - old, // that was how late the other channel shows the event
            )
        }

        /** [s] with its heard streams split between the ears, or back to both ears when they already are. */
        internal fun withEarsSplit(s: MultiViewSetup): MultiViewSetup {
            val heard = s.logins.filter { it in s.heard }
            if (heard.size < 2) return s
            val split = heard.mapIndexed { i, login -> login to if (i % 2 == 0) Ear.Left else Ear.Right }
            val ears = if (split.all { (login, ear) -> s.ear(login) == ear }) s.ears - heard.toSet() else s.ears + split
            return s.copy(ears = ears)
        }

        internal fun parseEars(text: String?): Map<String, Ear> = text.orEmpty().split(',').mapNotNull { part ->
            val login = part.substringBefore(':', "")
            val ear = runCatching { Ear.valueOf(part.substringAfter(':')) }.getOrNull()
            if (login.isBlank() || ear == null || ear == Ear.Both) null else login to ear
        }.toMap()

        internal fun parseDelays(text: String?): Map<String, Long> = text.orEmpty().split(',').mapNotNull { part ->
            val ms = part.substringAfter(':', "").toLongOrNull() ?: return@mapNotNull null
            part.substringBefore(':') to ms.coerceIn(-StreamLineUp.MAX_DELAY_MS, StreamLineUp.MAX_DELAY_MS)
        }.toMap()

        private val VALID = Regex("[a-z0-9_]{1,25}")
    }
}
