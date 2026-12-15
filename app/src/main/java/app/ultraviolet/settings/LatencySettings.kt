package app.ultraviolet.settings

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import app.ultraviolet.twitch.playback.LatencyFloor
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

private val Context.latencySettings by preferencesDataStore("latency")

/** How the latency target adapts (LatencyGovernor); Low / Normal itself stays in PlaybackPrefs. */
data class LatencyPrefs(
    /** Move the target out when the connection or the stream can't hold it, back in slowly when it can. */
    val adapt: Boolean = true,
    /** The lowest latency the player aims for; Auto: what the stream allows. */
    val floor: LatencyFloor = LatencyFloor.Auto,
)

@Singleton
class LatencySettings @Inject constructor(@ApplicationContext private val context: Context) {
    private val adaptKey = booleanPreferencesKey("adapt")
    private val floorKey = stringPreferencesKey("floor")

    val prefs: Flow<LatencyPrefs> = context.latencySettings.data.map {
        val d = LatencyPrefs()
        LatencyPrefs(
            adapt = it[adaptKey] ?: d.adapt,
            floor = it[floorKey]?.let { name -> LatencyFloor.entries.firstOrNull { f -> f.name == name } } ?: d.floor,
        )
    }.distinctUntilChanged()

    suspend fun setAdapt(on: Boolean) = context.latencySettings.edit { it[adaptKey] = on }
    suspend fun setFloor(floor: LatencyFloor) = context.latencySettings.edit { it[floorKey] = floor.name }
}
