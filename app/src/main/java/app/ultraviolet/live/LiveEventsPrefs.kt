package app.ultraviolet.live

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.preferencesDataStore
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

private val Context.liveEventsStore by preferencesDataStore("live_events")

/** Settings › Live events. */
@Singleton
class LiveEventsPrefs @Inject constructor(@ApplicationContext private val context: Context) {
    private val enabledKey = booleanPreferencesKey("enabled")

    /**
     * Read polls, predictions, hype trains, pinned messages and channel point redemptions of the channel being
     * watched through Twitch's website connection (Hermes). On by default; it's one light socket while chat is open.
     */
    val enabled: Flow<Boolean> = context.liveEventsStore.data.map { it[enabledKey] ?: true }.distinctUntilChanged()

    suspend fun setEnabled(on: Boolean) {
        context.liveEventsStore.edit { it[enabledKey] = on }
    }
}
