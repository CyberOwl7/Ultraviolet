package app.ultraviolet.events

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import app.ultraviolet.storage.guardedDataStore
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

private val Context.eventStore by guardedDataStore("event_bars")

/** Settings › Live events: which kinds of bars show over the chat. All on by default. */
@Singleton
class EventPrefs @Inject constructor(@ApplicationContext private val context: Context) {
    enum class Kind(internal val key: String) {
        /** Twitch's own events: the gift sub levels and the bars of the event book. */
        Events("events"),
        /** Hype trains, also one about to start. */
        Trains("trains"),
        /** Polls and predictions. */
        Polls("polls"),
        Leaderboards("leaderboards"),
        /** The streamer's goals and charity drives. */
        Goals("goals"),
        Sponsors("sponsors"),
        /** The pinned message, where the viewer isn't a moderator (they have their own). */
        Pins("pins"),
        Extensions("extensions"),
    }

    val shown: Flow<Set<Kind>> = context.eventStore.data
        .map { p -> Kind.entries.filterTo(LinkedHashSet<Kind>()) { p[booleanPreferencesKey(it.key)] ?: true } as Set<Kind> }
        .distinctUntilChanged()

    suspend fun set(kind: Kind, on: Boolean) {
        context.eventStore.edit { it[booleanPreferencesKey(kind.key)] = on }
    }
}
