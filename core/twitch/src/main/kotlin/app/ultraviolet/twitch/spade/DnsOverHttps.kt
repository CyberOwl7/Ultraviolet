package app.ultraviolet.twitch.spade

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.Dns
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.InetAddress
import java.net.UnknownHostException

/**
 * Looks host names up over HTTPS (Cloudflare, then Google), past the phone's DNS. For MinuteWatched only: ad-blocking
 * DNS (AdGuard and the like) answers spade, Twitch's analytics address, with a blocked address, so the report the
 * user turned on never connected ("Failed to connect to spade.twitch.tv/…"). The resolvers are reached by IP, so
 * their own names don't need the phone's DNS either. IPv4 (A records) is enough here.
 */
class DnsOverHttps(private val http: OkHttpClient, private val resolvers: List<String> = RESOLVERS) : Dns {
    override fun lookup(hostname: String): List<InetAddress> {
        for (resolver in resolvers) {
            val addresses = runCatching { ask(resolver, hostname) }.getOrNull()
            if (!addresses.isNullOrEmpty()) return addresses
        }
        throw UnknownHostException("$hostname: no answer over HTTPS")
    }

    private fun ask(resolver: String, hostname: String): List<InetAddress> {
        val url = resolver.toHttpUrl().newBuilder().addQueryParameter("name", hostname).addQueryParameter("type", "A").build()
        val request = Request.Builder().url(url).header("Accept", "application/dns-json").build()
        val body = http.newCall(request).execute().use { if (it.isSuccessful) it.body.string() else return emptyList() }
        return addressesIn(body).map { InetAddress.getByName(it) } // numeric: no lookup
    }

    companion object {
        val RESOLVERS = listOf("https://1.1.1.1/dns-query", "https://8.8.8.8/resolve")

        /** The A records' addresses in a DNS JSON answer (CNAMEs skipped); none for a blocked or failed one. */
        fun addressesIn(json: String): List<String> = runCatching {
            Json.parseToJsonElement(json).jsonObject["Answer"]?.jsonArray.orEmpty()
                .map { it.jsonObject }
                .filter { it["type"]?.jsonPrimitive?.int == 1 }
                .mapNotNull { it["data"]?.jsonPrimitive?.content }
                .filter { IPV4.matches(it) && !isBlockAnswer(it) }
        }.getOrDefault(emptyList())

        /** Addresses blockers answer with instead of the real one. */
        fun isBlockAnswer(ip: String): Boolean = ip == "0.0.0.0" || ip.startsWith("127.")

        private val IPV4 = Regex("""\d{1,3}(\.\d{1,3}){3}""")
    }
}
