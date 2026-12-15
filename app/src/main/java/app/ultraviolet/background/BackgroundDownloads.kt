package app.ultraviolet.background

import android.content.Context
import android.net.ConnectivityManager
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.preferencesDataStore
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ProcessLifecycleOwner
import androidx.work.Constraints
import androidx.work.NetworkType
import app.ultraviolet.playback.NowPlaying
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

private val Context.backgroundDownloadsStore by preferencesDataStore("background_downloads")

/**
 * The rules for downloads the app starts on its own, in the background (pre-loading emotes now; any later prefetch
 * work should use this too):
 * - **Wi-Fi only** ([wifiOnly], Settings, on by default): only on an unmetered network. WorkManager jobs get it
 *   through [constraints]; work running in the app process can ask [networkAllowed].
 * - **Never during active use** ([inActiveUse]): not while the app is on screen or a stream plays (also in the
 *   background or the mini player), so it never competes with the stream for bandwidth, CPU or battery.
 * - Battery and storage not low (in [constraints]).
 */
@Singleton
class BackgroundDownloads @Inject constructor(
    @ApplicationContext private val context: Context,
    private val nowPlaying: NowPlaying,
) {
    private val wifiOnlyKey = booleanPreferencesKey("wifi_only")

    /** Background downloads wait for Wi-Fi (an unmetered network). On by default. */
    val wifiOnly: Flow<Boolean> = context.backgroundDownloadsStore.data.map { it[wifiOnlyKey] ?: true }.distinctUntilChanged()

    suspend fun setWifiOnly(on: Boolean) {
        context.backgroundDownloadsStore.edit { it[wifiOnlyKey] = on }
    }

    /** WorkManager constraints for background download work under the current setting. */
    suspend fun constraints(): Constraints = constraintsFor(wifiOnly.first())

    /** For work that runs inside the app process: may it download over the current network now? */
    suspend fun networkAllowed(): Boolean {
        val cm = context.getSystemService(ConnectivityManager::class.java) ?: return false
        if (cm.activeNetwork == null) return false
        return !wifiOnly.first() || !cm.isActiveNetworkMetered
    }

    /**
     * True while the user is using the app: it is on screen, or a stream is playing (mini player, background audio)
     * other than [except] (the background lurk's own playback, which isn't the user's).
     */
    fun inActiveUse(except: String? = null): Boolean = inUse(
        ProcessLifecycleOwner.get().lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED),
        nowPlaying.channel.value?.login,
        except,
    )

    companion object {
        /** [inActiveUse]'s rule: on screen, or [playing] a stream other than [except]. */
        fun inUse(visible: Boolean, playing: String?, except: String?): Boolean = visible || (playing != null && playing != except)

        fun constraintsFor(wifiOnly: Boolean): Constraints = Constraints.Builder()
            .setRequiredNetworkType(if (wifiOnly) NetworkType.UNMETERED else NetworkType.CONNECTED)
            .setRequiresBatteryNotLow(true)
            .setRequiresStorageNotLow(true)
            .build()
    }
}
