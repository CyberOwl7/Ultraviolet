package app.ultraviolet.settings

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import app.ultraviolet.R
import app.ultraviolet.di.AppScope
import app.ultraviolet.language.AppTexts
import app.ultraviolet.playback.NetworkMonitor
import app.ultraviolet.storage.guardedDataStore
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton

private val Context.dataSaverSettings by guardedDataStore("data_saver")

/** What the app does on mobile data or another metered connection (a hotspot, Wi-Fi marked as metered). */
enum class MeteredAction {
    /** Nothing beyond the quality for mobile data (Settings › Player), the default. */
    Off,
    /** Video kept under [DataSaverPrefs.maxVideoKbps]. */
    LimitBandwidth,
    /** Streams and videos stop (the main player, mini player, multi-view, the video player); chat, images and the rest keep working. */
    StopStreams,
    /** Nothing goes out at all: streams stop and every connection the app makes is refused. */
    CutConnection,
}

/** What happens once the day's mobile data limit ([DataSaverPrefs.dailyCapMb]) is used up. */
enum class CapAction {
    /** Video kept to the lowest quality (about 160p). */
    LowestQuality,
    /** Sound only. */
    AudioOnly,
    /** Streams stop, as [MeteredAction.StopStreams]. */
    StopStreams,
}

data class DataSaverPrefs(
    val action: MeteredAction = MeteredAction.Off,
    /** The video bitrate cap for [MeteredAction.LimitBandwidth], in kbit/s. */
    val maxVideoKbps: Int = DataSaverDecision.DEFAULT_KBPS,
    /** A stream stopped for metered data starts again by itself back on an unmetered network. */
    val resumeUnmetered: Boolean = true,
    /** Mobile data (metered networks) the app may use per day before [capAction]; 0: no limit. */
    val dailyCapMb: Int = 0,
    val capAction: CapAction = CapAction.LowestQuality,
)

/** What the data saver asks for right now: pure, so it can be tested without Android. */
data class DataSaverDecision(
    val stopStreams: Boolean,
    val blockAll: Boolean,
    val maxVideoBitrate: Int?,
    /** Streams play sound only (the day's mobile data limit is used up). */
    val audioOnly: Boolean = false,
    /** The day's mobile data limit is used up (and applies now: metered, not "Play anyway"). */
    val capReached: Boolean = false,
) {
    companion object {
        val NONE = DataSaverDecision(stopStreams = false, blockAll = false, maxVideoBitrate = null)
        /** The bitrate cap for [CapAction.LowestQuality]: only the lowest rendition fits. */
        const val LOWEST_BITRATE = 250_000
        /** The daily limits offered in Settings, in MB (0: none). */
        val CAP_CHOICES = listOf(0, 250, 500, 1_000, 2_000, 3_000, 5_000, 10_000)
        const val DEFAULT_KBPS = 1_500
        /** The caps offered in Settings: 160p is about 250, 480p about 1500, 1080p60 about 6000 kbit/s on Twitch. */
        val KBPS_CHOICES = listOf(250, 400, 700, 1_000, 1_500, 2_500, 3_500, 5_000)

        /**
         * Whether video downloads keep off metered networks: with anything set for them, as a video is gigabytes at the
         * quality picked for it, or with the day's limit used up. "Play anyway" is for what plays, not for these.
         */
        fun holdsDownloads(prefs: DataSaverPrefs, mobileBytesToday: Long): Boolean =
            prefs.action != MeteredAction.Off || capUsedUp(prefs, mobileBytesToday)

        private fun capUsedUp(prefs: DataSaverPrefs, mobileBytesToday: Long): Boolean =
            prefs.dailyCapMb > 0 && mobileBytesToday >= prefs.dailyCapMb * 1_000_000L

        /**
         * [allowed]: "Play anyway" was tapped on this metered network. [mobileBytesToday]: what the app used on
         * metered networks today, for the daily limit.
         */
        fun of(prefs: DataSaverPrefs, metered: Boolean, allowed: Boolean, mobileBytesToday: Long = 0): DataSaverDecision {
            if (!metered || allowed) return NONE
            val base = when (prefs.action) {
                MeteredAction.Off -> NONE
                MeteredAction.LimitBandwidth -> NONE.copy(maxVideoBitrate = prefs.maxVideoKbps.coerceAtLeast(100) * 1_000)
                MeteredAction.StopStreams -> NONE.copy(stopStreams = true)
                MeteredAction.CutConnection -> NONE.copy(stopStreams = true, blockAll = true)
            }
            if (!capUsedUp(prefs, mobileBytesToday)) return base
            return when (prefs.capAction) {
                CapAction.LowestQuality -> base.copy(maxVideoBitrate = minOf(base.maxVideoBitrate ?: Int.MAX_VALUE, LOWEST_BITRATE), capReached = true)
                CapAction.AudioOnly -> base.copy(audioOnly = true, capReached = true)
                CapAction.StopStreams -> base.copy(stopStreams = true, capReached = true)
            }
        }
    }
}

/** A request refused because Settings › Data saver cuts the connection on metered networks. */
class DataSaverBlocked : IOException(AppTexts.get(R.string.reason_data_saver))

/** Settings › Data saver. A setting, not account data: logging out keeps it. */
@Singleton
class DataSaverSettings @Inject constructor(@ApplicationContext private val context: Context) {
    private val actionKey = stringPreferencesKey("metered_action")
    private val kbpsKey = intPreferencesKey("max_video_kbps")
    private val resumeKey = booleanPreferencesKey("resume_unmetered")
    private val capKey = intPreferencesKey("daily_cap_mb")
    private val capActionKey = stringPreferencesKey("cap_action")

    val prefs: Flow<DataSaverPrefs> = context.dataSaverSettings.data.map { p ->
        val d = DataSaverPrefs()
        DataSaverPrefs(
            action = enumOr(p[actionKey], d.action),
            maxVideoKbps = p[kbpsKey] ?: d.maxVideoKbps,
            resumeUnmetered = p[resumeKey] ?: d.resumeUnmetered,
            dailyCapMb = p[capKey] ?: d.dailyCapMb,
            capAction = enumOr(p[capActionKey], d.capAction),
        )
    }.distinctUntilChanged()

    suspend fun setAction(a: MeteredAction) = context.dataSaverSettings.edit { it[actionKey] = a.name }
    suspend fun setMaxVideoKbps(kbps: Int) = context.dataSaverSettings.edit { it[kbpsKey] = kbps }
    suspend fun setResumeUnmetered(on: Boolean) = context.dataSaverSettings.edit { it[resumeKey] = on }
    suspend fun setDailyCapMb(mb: Int) = context.dataSaverSettings.edit { it[capKey] = mb }
    suspend fun setCapAction(a: CapAction) = context.dataSaverSettings.edit { it[capActionKey] = a.name }
}

/**
 * The data saver at work: the player service, multi-view and the video player follow [decisions]; the app's HTTP client asks
 * [blocksAll] before every request. "Play anyway" ([allowForNow]) lasts until the next unmetered network.
 */
@Singleton
class DataSaver @Inject constructor(
    settings: DataSaverSettings,
    private val network: NetworkMonitor,
    usage: DataUsage,
    @AppScope scope: CoroutineScope,
) {
    /** Null until it is read, a moment after the app starts. */
    private val stored: StateFlow<DataSaverPrefs?> =
        settings.prefs.catch { emit(DataSaverPrefs()) }.stateIn(scope, SharingStarted.Eagerly, null)
    val prefs: StateFlow<DataSaverPrefs> = stored.filterNotNull().stateIn(scope, SharingStarted.Eagerly, DataSaverPrefs())
    private val allowed = MutableStateFlow(false)

    val decisions: Flow<DataSaverDecision> = combine(stored.filterNotNull(), network.onlineStates(), allowed, usage.today) { p, net, ok, today ->
        // Back on an unmetered network: "Play anyway" is used up.
        if (!net.metered && ok) allowed.value = false
        DataSaverDecision.of(p, net.metered, ok && net.metered, today.mobileBytes)
    }.distinctUntilChanged()

    /** Downloads wait for an unmetered network ([DataSaverDecision.holdsDownloads]). */
    val holdsDownloads: Flow<Boolean> = combine(stored.filterNotNull(), usage.today) { p, today ->
        DataSaverDecision.holdsDownloads(p, today.mobileBytes)
    }.distinctUntilChanged()

    /** Whether a stream stopped for metered data plays again now that [decisions] lets it: also after "Play anyway". */
    fun mayResume(): Boolean = prefs.value.resumeUnmetered || network.current().metered

    /** "Play anyway": the data saver steps aside on this metered network. */
    fun allowForNow() {
        allowed.value = true
    }

    /**
     * Read on the calling thread (OkHttp's): cheap while the data saver doesn't cut the connection. The first requests
     * after a cold start wait for the setting to be read, or they would go out on mobile data whatever it says.
     */
    fun blocksAll(): Boolean {
        val prefs = stored.value ?: runBlocking { withTimeoutOrNull(READ_WAIT_MS) { stored.filterNotNull().first() } } ?: return false
        if (prefs.action != MeteredAction.CutConnection || allowed.value) return false
        val net = network.current()
        if (!net.metered) allowed.value = false
        return net.online && net.metered
    }

    private companion object {
        /** Reading takes milliseconds; this only bounds a phone whose storage hangs. */
        const val READ_WAIT_MS = 3_000L
    }
}
