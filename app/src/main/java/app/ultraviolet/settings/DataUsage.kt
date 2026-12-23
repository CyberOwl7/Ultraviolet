package app.ultraviolet.settings

import android.content.Context
import android.net.TrafficStats
import android.os.Process
import app.ultraviolet.debug.DebugLog
import app.ultraviolet.di.AppScope
import app.ultraviolet.playback.NetworkMonitor
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.time.LocalDate
import javax.inject.Inject
import javax.inject.Singleton

/** Bytes the app moved on one day: on metered networks (mobile data, hotspots) and on the others (Wi-Fi). */
@Serializable
data class UsageDay(
    @SerialName("d") val day: String = "",
    @SerialName("m") val mobileBytes: Long = 0,
    @SerialName("w") val wifiBytes: Long = 0,
)

@Serializable
data class UsageLog(val days: List<UsageDay> = emptyList()) {
    /** [bytes] more on [day], on a [metered] network or not; the newest [keep] days kept. */
    fun add(day: LocalDate, bytes: Long, metered: Boolean, keep: Int = 62): UsageLog {
        if (bytes <= 0) return this
        val key = day.toString()
        val old = days.firstOrNull { it.day == key } ?: UsageDay(key)
        val new = if (metered) old.copy(mobileBytes = old.mobileBytes + bytes) else old.copy(wifiBytes = old.wifiBytes + bytes)
        return UsageLog((days.filter { it.day != key } + new).sortedBy { it.day }.takeLast(keep))
    }

    fun on(day: LocalDate): UsageDay = days.firstOrNull { it.day == day.toString() } ?: UsageDay(day.toString())

    /** Totals of the days from [from] on (included). */
    fun since(from: LocalDate): UsageDay {
        val key = from.toString()
        val inRange = days.filter { it.day >= key }
        return UsageDay("", inRange.sumOf { it.mobileBytes }, inRange.sumOf { it.wifiBytes })
    }
}

/**
 * Counts what the whole app sends and receives (Android's per-app traffic counters, so video, chat and images
 * alike), split into metered and other networks by the network in use when counted, per day. For Settings › Data
 * saver and its daily mobile data limit ([DataSaver]). Kept on the phone in a small file.
 */
@Singleton
class DataUsage @Inject constructor(
    @ApplicationContext context: Context,
    private val network: NetworkMonitor,
    @AppScope private val scope: CoroutineScope,
) {
    private val file = File(context.filesDir, "data_usage.json")
    private val json = Json { ignoreUnknownKeys = true }
    private val uid = Process.myUid()
    private val _log = MutableStateFlow(UsageLog())
    val log: StateFlow<UsageLog> = _log.asStateFlow()
    private val _today = MutableStateFlow(UsageDay(LocalDate.now().toString()))
    /** Today's use, updated every few seconds. */
    val today: StateFlow<UsageDay> = _today.asStateFlow()

    init {
        scope.launch { run() }
    }

    fun clear() {
        _log.value = UsageLog()
        _today.value = UsageDay(LocalDate.now().toString())
        scope.launch(Dispatchers.IO) { file.delete() }
    }

    private suspend fun run() {
        _log.value = withContext(Dispatchers.IO) {
            runCatching { if (file.exists()) json.decodeFromString<UsageLog>(file.readText()) else UsageLog() }.getOrDefault(UsageLog())
        }
        _today.value = _log.value.on(LocalDate.now())
        var last = counted() ?: run {
            DebugLog.warn(TAG, "Traffic counters not available on this phone: no data usage")
            return
        }
        var sinceSave = 0L
        // Something was counted since the file was last written: an idle app doesn't write it again every minute.
        var unsaved = false
        var tick = TICK_MS
        while (true) {
            delay(tick)
            sinceSave += tick
            val now = counted() ?: continue
            // A counter that went back (reset) counts from there.
            val delta = if (now >= last) now - last else now
            last = now
            // Nothing moved (nothing playing, no chat open): looked at less often until something does.
            tick = if (delta > 0) TICK_MS else IDLE_TICK_MS
            val day = LocalDate.now()
            if (delta > 0) {
                // Asked only when there is something to count (a call into Android's connectivity service).
                val metered = network.current().metered
                // update: clear() (another thread) isn't undone by a count that read the log just before it.
                _log.update { it.add(day, delta, metered) }
                unsaved = true
            }
            _today.value = _log.value.on(day)
            if (sinceSave >= SAVE_EVERY_MS && unsaved) {
                sinceSave = 0
                unsaved = false
                val snapshot = _log.value
                withContext(Dispatchers.IO) { runCatching { file.writeText(json.encodeToString(UsageLog.serializer(), snapshot)) } }
            }
        }
    }

    /** Bytes received and sent by the app so far (since boot), or null when Android doesn't count them. */
    private fun counted(): Long? {
        val rx = TrafficStats.getUidRxBytes(uid)
        val tx = TrafficStats.getUidTxBytes(uid)
        if (rx == TrafficStats.UNSUPPORTED.toLong() || tx == TrafficStats.UNSUPPORTED.toLong()) return null
        return rx + tx
    }

    private companion object {
        const val TAG = "playback"
        const val TICK_MS = 5_000L
        const val IDLE_TICK_MS = 15_000L
        const val SAVE_EVERY_MS = 60_000L
    }
}
