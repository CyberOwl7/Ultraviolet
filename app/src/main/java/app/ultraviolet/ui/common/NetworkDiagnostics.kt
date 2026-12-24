package app.ultraviolet.ui.common

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import app.ultraviolet.R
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
                if (lp.isPrivateDnsActive) lp.privateDnsServerName ?: context.getString(R.string.network_private_dns_auto) else null
            }
        } else {
            null
        }
        val twitch = resolves("id.twitch.tv")
        val other = resolves("dns.google")
        when {
            twitch && other -> context.getString(R.string.network_works_again)
            network == null || !online -> context.getString(R.string.network_none)
            !twitch && !other ->
                context.getString(R.string.network_blocked) +
                    privateDns?.let { " " + context.getString(R.string.network_blocked_private_dns, it) }.orEmpty()
            privateDns != null -> context.getString(R.string.network_dns_blocks_twitch_private, privateDns)
            else -> context.getString(R.string.network_dns_blocks_twitch)
        }
    }

    private fun resolves(host: String): Boolean =
        runCatching { InetAddress.getAllByName(host).isNotEmpty() }.getOrDefault(false)
}
