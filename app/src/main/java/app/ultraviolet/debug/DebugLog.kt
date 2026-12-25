package app.ultraviolet.debug

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.util.Log
import app.ultraviolet.twitch.TwitchApiException
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * The app's in-memory debug log: the last [CAPACITY] events (playback errors, ad-block decisions, chat connection
 * states, network changes, logins, background checks), shown and shared from Settings › Debug.
 *
 * Call it from anywhere, any thread: `DebugLog.log("chat", "Reconnecting after 3 s")`, `DebugLog.warn(...)`,
 * `DebugLog.error("playback", "Stream failed", e)`. Everything is passed through [Redactor] when it is added, so a
 * token that slips into a message never lands in a shared report; still, don't log tokens, account names, chat
 * messages or addresses on purpose. Nothing is written to disk except the last crash (see [installCrashSaver]).
 */
object DebugLog {
    enum class Level { Info, Warn, Error }

    data class Entry(val timeMs: Long, val level: Level, val tag: String, val message: String) {
        fun format(): String = "${TIME.get()!!.format(Date(timeMs))} ${level.name.first()} [$tag] $message"
    }

    const val CAPACITY = 500

    private val entries = ArrayDeque<Entry>(CAPACITY)
    private val lock = Any()

    /** For tests. */
    internal var clock: () -> Long = System::currentTimeMillis

    /** Also echo to Logcat (off in unit tests, where android.util.Log isn't available). */
    @Volatile internal var logcat = true

    fun log(tag: String, message: String) = add(Level.Info, tag, message)

    fun warn(tag: String, message: String) = add(Level.Warn, tag, message)

    fun error(tag: String, message: String, error: Throwable? = null) =
        add(Level.Error, tag, if (error == null) message else "$message: ${describe(error)}")

    /** Oldest first. */
    fun entries(): List<Entry> = synchronized(lock) { entries.toList() }

    fun clear() = synchronized(lock) { entries.clear() }

    private fun add(level: Level, tag: String, message: String) {
        val entry = Entry(clock(), level, tag.take(24), Redactor.redact(message).take(MAX_MESSAGE))
        synchronized(lock) {
            if (entries.size >= CAPACITY) entries.removeFirst()
            entries.addLast(entry)
        }
        if (logcat) {
            runCatching {
                Log.println(
                    when (level) { Level.Info -> Log.INFO; Level.Warn -> Log.WARN; Level.Error -> Log.ERROR },
                    "UV/${entry.tag}",
                    entry.message,
                )
            }
        }
    }

    /** "IOException: timeout", plus the cause's, without the stack trace. */
    fun describe(e: Throwable): String = kind(e) + (e.cause?.takeIf { it !== e }?.let { " (cause ${kind(it)})" } ?: "")

    /** What failed, without its message (which can quote Twitch's answer or name a host): "HTTP 503", "IOException". */
    fun kind(e: Throwable): String = if (e is TwitchApiException) "HTTP ${e.status}" else e.javaClass.simpleName

    /**
     * What a failure's [text] tells without quoting it, as it may be Twitch's own words or an exception's message (with a
     * host name): the HTTP status, Twitch's code ("FORBIDDEN"), or what kind of trouble it was.
     */
    fun reason(text: String): String {
        STATUS.find(text)?.let { return "HTTP ${it.value}" }
        CODE.find(text)?.let { return it.value }
        return when {
            text.contains("resolve host", ignoreCase = true) -> "host not found"
            text.contains("timeout", ignoreCase = true) || text.contains("timed out", ignoreCase = true) -> "timed out"
            text.contains("network lost", ignoreCase = true) -> "network lost"
            text.contains("connect", ignoreCase = true) || text.contains("closed", ignoreCase = true) || text.contains("reset", ignoreCase = true) -> "connection failed"
            else -> "refused or failed"
        }
    }

    private val STATUS = Regex("(?<![\\w.:])[45]\\d\\d(?!\\w|\\.\\d)")
    private val CODE = Regex("\\b[A-Z]{2,}(_[A-Z]+)+\\b|\\b(FORBIDDEN|UNAUTHORIZED|UNKNOWN|DISABLED)\\b")

    // ---- Network changes ------------------------------------------------------------------------------------------

    private var watching = false

    /**
     * Logs when the default network comes, goes or changes type (Wi-Fi, mobile, VPN; metered). Passive: Android
     * calls back on changes it tracks anyway, so it costs nothing while nothing changes.
     */
    fun watchNetwork(context: Context) {
        if (watching) return
        val cm = context.getSystemService(ConnectivityManager::class.java) ?: return
        watching = runCatching {
            cm.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
                private var last = ""

                override fun onAvailable(network: Network) = log("network", "Connected")

                override fun onLost(network: Network) {
                    last = ""
                    warn("network", "Connection lost")
                }

                override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
                    val kind = buildList {
                        if (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) add("Wi-Fi")
                        if (caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)) add("mobile")
                        if (caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)) add("ethernet")
                        if (caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) add("VPN")
                        if (!caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)) add("metered")
                        if (!caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)) add("not validated")
                    }.joinToString(", ")
                    if (kind != last) {
                        last = kind
                        log("network", "Network: $kind")
                    }
                }
            })
        }.isSuccess
    }

    // ---- Last crash -------------------------------------------------------------------------------------------------

    private const val CRASH_FILE = "last-crash.txt"

    /**
     * When the app crashes, keeps the crash and the last log lines in a small file (app-private storage), so the next
     * debug report can include them. The previous handler (Android's) still runs afterwards.
     */
    fun installCrashSaver(context: Context) {
        val file = File(context.filesDir, CRASH_FILE)
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, e ->
            runCatching {
                val text = buildString {
                    appendLine("Crash at ${Date()} on thread ${thread.name}")
                    appendLine(Redactor.redact(e.stackTraceToString()).take(12_000))
                    appendLine("Last log lines:")
                    entries().takeLast(60).forEach { appendLine(it.format()) }
                }
                file.writeText(text)
            }
            previous?.uncaughtException(thread, e)
        }
    }

    fun lastCrash(context: Context): String? = runCatching { File(context.filesDir, CRASH_FILE).takeIf { it.exists() }?.readText() }.getOrNull()

    fun clearLastCrash(context: Context) {
        runCatching { File(context.filesDir, CRASH_FILE).delete() }
    }

    private const val MAX_MESSAGE = 1_000
    private val TIME = ThreadLocal.withInitial { SimpleDateFormat("HH:mm:ss.SSS", Locale.ROOT) }
}
