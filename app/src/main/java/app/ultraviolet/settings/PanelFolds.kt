package app.ultraviolet.settings

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import app.ultraviolet.di.AppScope
import app.ultraviolet.storage.guardedDataStore
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton

private val Context.panelFolds by guardedDataStore("panel_folds")

/** The parts between the video and the chat that a swipe folds away. */
enum class FoldPart {
    /** Title, tags and stats under the player (portrait). */
    Info,
    /** The stats above the chat (landscape). */
    LandscapeStats,
    /** The event bars over the chat: gift sub events, leaderboards, hype trains, polls, the pinned message. */
    Bars,
}

/** How a part is when a channel opens. */
enum class FoldStart {
    /** The way it was left, on whatever channel that was (the default). */
    AsLeft,
    Shown,
    Folded,
}

/** Which parts are folded away: how they start (Settings), and how the viewer left them. */
@Singleton
class PanelFolds @Inject constructor(@ApplicationContext private val context: Context, @AppScope private val scope: CoroutineScope) {
    /** [folded]: the parts as last left. */
    data class Stored(val info: FoldStart = FoldStart.AsLeft, val bars: FoldStart = FoldStart.AsLeft, val folded: Set<FoldPart> = emptySet()) {
        /** Whether [part] is shown when a channel opens. */
        fun opensShown(part: FoldPart): Boolean = when (if (part == FoldPart.Bars) bars else info) {
            FoldStart.AsLeft -> part !in folded
            FoldStart.Shown -> true
            FoldStart.Folded -> false
        }
    }

    private val infoKey = stringPreferencesKey("info_start")
    private val barsKey = stringPreferencesKey("bars_start")
    private val foldedKey = stringSetPreferencesKey("folded")

    /** Null until read. */
    val stored: StateFlow<Stored?> = context.panelFolds.data.map { p ->
        Stored(
            info = enumOr(p[infoKey], FoldStart.AsLeft),
            bars = enumOr(p[barsKey], FoldStart.AsLeft),
            folded = FoldPart.entries.filterTo(HashSet()) { it.name in p[foldedKey].orEmpty() },
        )
    }.stateIn(scope, SharingStarted.Eagerly, null)

    /** The channel on screen and what was folded or unfolded there: turning the phone or coming back doesn't start over. */
    private var channel: String? = null
    private val here = HashMap<FoldPart, Boolean>()

    @Synchronized
    fun isShown(part: FoldPart, channel: String): Boolean {
        goTo(channel)
        return here[part] ?: (stored.value ?: Stored()).opensShown(part)
    }

    /** The viewer folded [part] away or got it back. */
    @Synchronized
    fun left(part: FoldPart, channel: String, shown: Boolean) {
        goTo(channel)
        if (here.put(part, shown) == shown) return
        scope.launch {
            context.panelFolds.edit { p ->
                val folded = p[foldedKey].orEmpty()
                p[foldedKey] = if (shown) folded - part.name else folded + part.name
            }
        }
    }

    private fun goTo(channel: String) {
        if (this.channel == channel) return
        this.channel = channel
        here.clear()
    }

    suspend fun setInfo(start: FoldStart) = context.panelFolds.edit { it[infoKey] = start.name }
    suspend fun setBars(start: FoldStart) = context.panelFolds.edit { it[barsKey] = start.name }
}
