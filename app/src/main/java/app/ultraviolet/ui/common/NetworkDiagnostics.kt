package app.ultraviolet.ui.common

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import app.ultraviolet.debug.DebugLog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.ConnectException
import java.net.InetAddress
import java.net.SocketTimeoutException
import java.net.UnknownHostException

/**
 * Turns "Unable to resolve host" and similar into a reason the user can act on, by checking what Android reports
 * for this app's network and whether Twitch, and an unrelated host, can be looked up.
 */
object NetworkDiagnostics {
    fun isNetworkError(e: Throwable): Boolean =
        e is UnknownHostException || e is ConnectException || e is SocketTimeoutException ||
            e.cause?.let(::isNetworkError) == true

    suspend fun explain(context: Context, error: Throwable): String = withContext(Dispatchers.IO) {
        DebugLog.error("net", if (isNetworkError(error)) "Network error" else "Request failed", error)
        if (!isNetworkError(error)) return@withContext error.message ?: error.toString()
        val cm = context.getSystemService(ConnectivityManager::class.java)
        val network = cm.activeNetwork
        val caps = network?.let { cm.getNetworkCapabilities(it) }
        val online = caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
        val privateDns = if (Build.VERSION.SDK_INT >= 28) {
            network?.let { cm.getLinkProperties(it) }?.let { lp ->
                if (lp.isPrivateDnsActive) lp.privateDnsServerName ?: "automatic" else null
            }
        } else {
            null
        }
        val twitch = resolves("id.twitch.tv")
        val other = resolves("dns.google")
        when {
            twitch && other -> "Twitch is reachable now. Try again."
            network == null || !online ->
                "Android reports no internet for Ultraviolet. If the device is online: on GrapheneOS open App info › " +
                    "Permissions › Network and allow it (for the debug build too, it's a separate app), check " +
                    "firewall/VPN apps, then force-stop Ultraviolet and open it again."
            !twitch && !other ->
                "Ultraviolet can't look up any address, although Android says the device is online. Something blocks " +
                    "this app's network: on GrapheneOS allow App info › Permissions › Network (and check it's the " +
                    "right app: the debug build is called app.ultraviolet.debug), check firewall/VPN apps, then " +
                    "force-stop Ultraviolet and open it again." +
                    (privateDns?.let { " Private DNS is on ($it): try turning it off." } ?: "")
            else ->
                "Your DNS blocks Twitch: other addresses work, id.twitch.tv doesn't" +
                    (privateDns?.let { " (Private DNS: $it)" } ?: "") +
                    ". Allow twitch.tv, ttvnw.net and jtvnw.net in your DNS/ad blocker, or turn Private DNS off."
        }
    }

    private fun resolves(host: String): Boolean =
        runCatching { InetAddress.getAllByName(host).isNotEmpty() }.getOrDefault(false)
}
