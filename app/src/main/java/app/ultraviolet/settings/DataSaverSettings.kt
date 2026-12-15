package app.ultraviolet.settings

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import app.ultraviolet.di.AppScope
import app.ultraviolet.playback.NetworkMonitor
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton

private val Context.dataSaverSettings by preferencesDataStore("data_saver")

/** What the app does on mobile data or another metered connection (a hotspot, Wi-Fi marked as metered). */
enum class MeteredAction {
    /** Nothing beyond the quality for mobile data (Settings › Player), the default. */
    Off,
    /** Video kept under [DataSaverPrefs.maxVideoKbps]. */
    LimitBandwidth,
    /** Streams stop (the main player, mini player, multi-view); chat, images and the rest keep working. */
    StopStreams,
    /** Nothing goes out at all: streams stop and every connection the app makes is refused. */
    CutConnection,
}

data class DataSaverPrefs(
    val action: MeteredAction = MeteredAction.Off,
    /** The video bitrate cap for [MeteredAction.LimitBandwidth], in kbit/s. */
    val maxVideoKbps: Int = DataSaverDecision.DEFAULT_KBPS,
    /** A stream stopped for metered data starts again by itself back on an unmetered network. */
    val resumeUnmetered: Boolean = true,
)

/** What the data saver asks for right now: pure, so it can be tested without Android. */
data class DataSaverDecision(val stopStreams: Boolean, val blockAll: Boolean, val maxVideoBitrate: Int?) {
    companion object {
        val NONE = DataSaverDecision(stopStreams = false, blockAll = false, maxVideoBitrate = null)
        const val DEFAULT_KBPS = 1_500
        /** The caps offered in Settings: 160p is about 250, 480p about 1500, 1080p60 about 6000 kbit/s on Twitch. */
        val KBPS_CHOICES = listOf(250, 400, 700, 1_000, 1_500, 2_500, 3_500, 5_000)

        /** [allowed]: "Play anyway" was tapped on this metered network. */
        fun of(prefs: DataSaverPrefs, metered: Boolean, allowed: Boolean): DataSaverDecision {
            if (!metered || allowed) return NONE
            return when (prefs.action) {
                MeteredAction.Off -> NONE
                MeteredAction.LimitBandwidth -> NONE.copy(maxVideoBitrate = prefs.maxVideoKbps.coerceAtLeast(100) * 1_000)
                MeteredAction.StopStreams -> NONE.copy(stopStreams = true)
                MeteredAction.CutConnection -> NONE.copy(stopStreams = true, blockAll = true)
            }
        }
    }
}

/** A request refused because Settings › Data saver cuts the connection on metered networks. */
class DataSaverBlocked : IOException("Blocked by the data saver (metered connection)")

/** Settings › Data saver. A setting, not account data: logging out keeps it. */
@Singleton
class DataSaverSettings @Inject constructor(@ApplicationContext private val context: Context) {
    private val actionKey = stringPreferencesKey("metered_action")
    private val kbpsKey = intPreferencesKey("max_video_kbps")
    private val resumeKey = booleanPreferencesKey("resume_unmetered")

    val prefs: Flow<DataSaverPrefs> = context.dataSaverSettings.data.map { p ->
        val d = DataSaverPrefs()
        DataSaverPrefs(
            action = MeteredAction.entries.firstOrNull { it.name == p[actionKey] } ?: d.action,
            maxVideoKbps = p[kbpsKey] ?: d.maxVideoKbps,
            resumeUnmetered = p[resumeKey] ?: d.resumeUnmetered,
        )
    }.distinctUntilChanged()

    suspend fun setAction(a: MeteredAction) = context.dataSaverSettings.edit { it[actionKey] = a.name }
    suspend fun setMaxVideoKbps(kbps: Int) = context.dataSaverSettings.edit { it[kbpsKey] = kbps }
    suspend fun setResumeUnmetered(on: Boolean) = context.dataSaverSettings.edit { it[resumeKey] = on }
}

/**
 * The data saver at work: the player service and multi-view follow [decisions]; the app's HTTP client asks
 * [blocksAll] before every request. "Play anyway" ([allowForNow]) lasts until the next unmetered network.
 */
@Singleton
class DataSaver @Inject constructor(
    settings: DataSaverSettings,
    private val network: NetworkMonitor,
    @AppScope scope: CoroutineScope,
) {
    val prefs: StateFlow<DataSaverPrefs> = settings.prefs.stateIn(scope, SharingStarted.Eagerly, DataSaverPrefs())
    private val allowed = MutableStateFlow(false)

    val decisions: Flow<DataSaverDecision> = combine(prefs, network.onlineStates(), allowed) { p, net, ok ->
        // Back on an unmetered network: "Play anyway" is used up.
        if (!net.metered && ok) allowed.value = false
        DataSaverDecision.of(p, net.metered, ok && net.metered)
    }.distinctUntilChanged()

    /** "Play anyway": the data saver steps aside on this metered network. */
    fun allowForNow() {
        allowed.value = true
    }

    /** Read on the calling thread (OkHttp's): cheap while the data saver doesn't cut the connection. */
    fun blocksAll(): Boolean {
        if (prefs.value.action != MeteredAction.CutConnection || allowed.value) return false
        val net = network.current()
        if (!net.metered) allowed.value = false
        return net.online && net.metered
    }
}
