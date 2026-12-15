package app.ultraviolet.playback

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Build
import app.ultraviolet.di.AppScope
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import javax.inject.Inject
import javax.inject.Singleton

/** The phone's connection as playback cares about it: is there one, and does it cost data (mobile, hotspot)? */
data class NetworkState(val online: Boolean, val metered: Boolean)

/**
 * Watches the default network (ConnectivityManager's callback) while something listens: the player service and
 * the multi-view use it for the quality per network and to tell a lost connection from a broken stream. The
 * callback is unregistered a few seconds after the last listener goes, so nothing runs while nothing plays.
 */
@Singleton
class NetworkMonitor @Inject constructor(
    @ApplicationContext context: Context,
    @AppScope scope: CoroutineScope,
) {
    private val connectivity = context.getSystemService(ConnectivityManager::class.java)

    /** The state right now, read synchronously (e.g. on the player's loading thread). */
    fun current(): NetworkState {
        val cm = connectivity ?: return NetworkState(online = true, metered = false)
        val caps = cm.activeNetwork?.let { runCatching { cm.getNetworkCapabilities(it) }.getOrNull() }
        return caps?.let(::stateOf) ?: NetworkState(online = false, metered = cm.isActiveNetworkMetered)
    }

    val state: StateFlow<NetworkState> = callbackFlow {
        val cm = connectivity
        if (cm == null) {
            trySend(NetworkState(online = true, metered = false))
            awaitClose {}
            return@callbackFlow
        }
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
                trySend(stateOf(caps))
            }

            override fun onLost(network: Network) {
                // The default network went away; another one may follow at once (onCapabilitiesChanged).
                trySend(current())
            }

            override fun onUnavailable() {
                trySend(NetworkState(online = false, metered = false))
            }
        }
        trySend(current())
        runCatching { cm.registerDefaultNetworkCallback(callback) }
        awaitClose { runCatching { cm.unregisterNetworkCallback(callback) } }
    }.distinctUntilChanged().stateIn(scope, SharingStarted.WhileSubscribed(STOP_AFTER_MS), current())

    /**
     * The network while there is one: a moment without (a tunnel, switching from Wi-Fi to mobile) is skipped, so
     * it doesn't count as a change of network. Starts with the current one even when offline right now.
     */
    fun onlineStates(): Flow<NetworkState> = state.filter { it.online }.onStart { emit(current().copy(online = true)) }
        .distinctUntilChanged()

    private fun stateOf(caps: NetworkCapabilities): NetworkState {
        val unmetered = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED) ||
            (Build.VERSION.SDK_INT >= 30 && caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_TEMPORARILY_NOT_METERED))
        return NetworkState(online = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET), metered = !unmetered)
    }

    private companion object {
        const val STOP_AFTER_MS = 5_000L
    }
}
