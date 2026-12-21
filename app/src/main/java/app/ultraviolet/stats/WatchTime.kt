package app.ultraviolet.stats

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.preferencesDataStore
import app.ultraviolet.channels.ChannelDirectory
import app.ultraviolet.debug.DebugLog
import app.ultraviolet.di.AppScope
import app.ultraviolet.streaks.WatchReporter
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import java.io.File
import java.time.LocalDate
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

private val Context.watchTimeStore by preferencesDataStore("watch_time")

/**
 * Keeps [WatchLog]: every [TICK_MS] it looks at what plays (main or mini player, multi-view tiles, background lurks,
 * as registered with [WatchReporter]) and adds the time; written to a file once a minute. Settings: the stats
 * screen's switch (on by default) and Clear. Nothing leaves the phone.
 */
@Singleton
class WatchTime @Inject constructor(
    @ApplicationContext private val context: Context,
    private val reporter: WatchReporter,
    private val directory: ChannelDirectory,
    @AppScope private val scope: CoroutineScope,
) {
    private val file = File(context.filesDir, "watch_time.json")
    private val json = Json { ignoreUnknownKeys = true }
    private val lock = Mutex()
    private val _log = MutableStateFlow<WatchLog?>(null)
    /** The log (null until read from the file). */
    val log: StateFlow<WatchLog?> = _log.asStateFlow()

    private val enabledKey = booleanPreferencesKey("enabled")
    val enabledFlow: Flow<Boolean> = context.watchTimeStore.data.map { it[enabledKey] ?: true }.distinctUntilChanged()
    val enabled: StateFlow<Boolean> = enabledFlow.stateIn(scope, SharingStarted.Eagerly, true)

    /** Login -> (read at, what it was): the category is read again every [SEEN_REREAD_MS]. */
    private val seen = ConcurrentHashMap<String, Pair<Long, WatchLog.Seen>>()
    private var dirty = false

    fun start() {
        scope.launch {
            load()
            enabledFlow.collectLatest { on ->
                if (!on) return@collectLatest
                try {
                    count()
                } finally {
                    // Turned off (or the app's scope ends): the seconds counted since the last save are kept.
                    withContext(NonCancellable) { save() }
                }
            }
        }
    }

    suspend fun setEnabled(on: Boolean) {
        context.watchTimeStore.edit { it[enabledKey] = on }
    }

    suspend fun clear() = lock.withLock {
        _log.value = WatchLog()
        dirty = false
        withContext(Dispatchers.IO) { file.delete() }
    }

    private suspend fun load() = lock.withLock {
        val read = withContext(Dispatchers.IO) {
            runCatching { if (file.exists()) json.decodeFromString<WatchLog>(file.readText()) else WatchLog() }
                .onFailure { DebugLog.warn(TAG, "Watch time log unreadable (${it.javaClass.simpleName}); starting a new one") }
                .getOrDefault(WatchLog())
        }
        _log.value = read.trimmed(LocalDate.now().minusDays(KEEP_DAYS))
    }

    private suspend fun count() {
        var sinceSave = 0L
        while (true) {
            delay(TICK_MS)
            val playing = withContext(Dispatchers.Main.immediate) {
                reporter.active()
                    .filter { runCatching { it.playing() }.getOrDefault(false) }
                    .map { it.login.lowercase() }
                    .distinct()
            }
            if (playing.isNotEmpty()) {
                val channels = playing.associateWith { login -> seenFor(login) }
                lock.withLock {
                    _log.value = (_log.value ?: WatchLog()).add(LocalDate.now(), TICK_MS / 1000, channels)
                    dirty = true
                }
            }
            sinceSave += TICK_MS
            if (sinceSave >= SAVE_EVERY_MS) {
                sinceSave = 0
                save()
            }
        }
    }

    /** What [login] is now (name, category), read in the background at most every [SEEN_REREAD_MS]. */
    private fun seenFor(login: String): WatchLog.Seen {
        val now = System.currentTimeMillis()
        val known = seen[login]
        if (known == null || now - known.first > SEEN_REREAD_MS) {
            seen[login] = now to (known?.second ?: WatchLog.Seen())
            scope.launch {
                try {
                    val user = directory.user(login) ?: return@launch
                    val stream = directory.stream(user)
                    seen[login] = now to WatchLog.Seen(user.displayName, stream?.gameName.orEmpty(), stream?.gameId.orEmpty())
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    DebugLog.warn(TAG, "Watch time: channel not read (${e.javaClass.simpleName})")
                }
            }
        }
        return seen[login]?.second ?: WatchLog.Seen()
    }

    private suspend fun save() = lock.withLock {
        if (!dirty) return@withLock
        val log = _log.value ?: return@withLock
        dirty = false
        withContext(Dispatchers.IO) {
            runCatching {
                val tmp = File(file.parentFile, file.name + ".tmp")
                tmp.writeText(json.encodeToString(WatchLog.serializer(), log))
                if (!tmp.renameTo(file)) {
                    file.delete()
                    tmp.renameTo(file)
                }
            }.onFailure { DebugLog.warn(TAG, "Watch time not saved (${it.javaClass.simpleName})") }
        }
    }

    /** The categories watched most over the last [days] days: (ID, name), for recommendations. */
    fun topCategories(days: Long = 30, max: Int = 3): List<Pair<String, String>> {
        val log = _log.value ?: return emptyList()
        val today = LocalDate.now()
        return WatchSummary.of(log, today.minusDays(days - 1), today).categories.take(max).map { it.id to it.name }
    }

    /** Channels watched over the last [days] days (lowercase logins). */
    fun watchedChannels(days: Long = 30): Set<String> {
        val log = _log.value ?: return emptySet()
        val today = LocalDate.now()
        return WatchSummary.of(log, today.minusDays(days - 1), today).channels.mapTo(HashSet()) { it.login }
    }

    private companion object {
        const val TAG = "stats"
        const val TICK_MS = 15_000L
        const val SAVE_EVERY_MS = 60_000L
        const val SEEN_REREAD_MS = 10 * 60_000L
        const val KEEP_DAYS = 800L
    }
}
