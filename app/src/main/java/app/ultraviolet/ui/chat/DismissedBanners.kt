package app.ultraviolet.ui.chat

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import app.ultraviolet.di.AppScope
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

private val Context.dismissedStore by preferencesDataStore("dismissed_banners")

/**
 * Banners dismissed over the chat (Shared Chat, polls, predictions, hype trains, pins), by event ID, so the same
 * event doesn't come back when the channel is opened again, also after the app restarts. Each dismissal is kept for
 * [KEEP_MS] (the events are long over by then); expired ones are dropped when loading and when adding. Logging out
 * forgets them all ([clear]).
 */
@Singleton
class DismissedBanners internal constructor(
    private val load: suspend () -> Set<String>,
    private val save: suspend (Set<String>) -> Unit,
    scope: CoroutineScope,
    private val clock: () -> Long,
) {
    @Inject constructor(@ApplicationContext context: Context, @AppScope scope: CoroutineScope) : this(
        load = { context.dismissedStore.data.first()[KEY].orEmpty() },
        save = { set -> context.dismissedStore.edit { it[KEY] = set } },
        scope = scope,
        clock = System::currentTimeMillis,
    )

    /** Key -> until when (epoch ms). */
    private val keys = ConcurrentHashMap<String, Long>()
    private val _version = MutableStateFlow(0)
    /** Counts up on every change (and once when the stored ones are loaded): banner flows recompute on it. */
    val version: StateFlow<Int> = _version.asStateFlow()
    private val writer = scope
    private val writes = Mutex()
    private val loaded = CompletableDeferred<Unit>()

    init {
        scope.launch {
            val now = clock()
            runCatching { load() }.getOrDefault(emptySet())
                .mapNotNull(::decode)
                .filter { it.second > now }
                .forEach { (key, until) -> keys.putIfAbsent(key, until) }
            loaded.complete(Unit)
            _version.update { it + 1 }
        }
    }

    operator fun contains(key: String): Boolean = (keys[key] ?: return false) > clock()

    fun add(key: String) {
        keys[key] = clock() + KEEP_MS
        _version.update { it + 1 }
        persist()
    }

    /** Brings a dismissed banner back (undo). */
    fun remove(key: String) {
        if (keys.remove(key) == null) return
        _version.update { it + 1 }
        persist()
    }

    /** Logging out: nothing of the last account's channels stays dismissed. */
    suspend fun clear() {
        loaded.await()
        writes.withLock {
            keys.clear()
            _version.update { it + 1 }
            runCatching { save(emptySet()) }
        }
    }

    /** Writes the current list (after the stored one was read, so nothing stored is lost; the last write wins). */
    private fun persist() {
        writer.launch {
            loaded.await()
            writes.withLock {
                val now = clock()
                keys.entries.removeIf { it.value <= now }
                runCatching { save(keys.entries.sortedByDescending { it.value }.take(MAX).map { encode(it.key, it.value) }.toSet()) }
            }
        }
    }

    companion object {
        /** Two days: long enough for a stream, short enough to keep the list small. */
        const val KEEP_MS = 48 * 3_600_000L
        private const val MAX = 400
        private val KEY = stringSetPreferencesKey("keys")

        internal fun encode(key: String, until: Long) = "$until|$key"
        internal fun decode(entry: String): Pair<String, Long>? {
            val until = entry.substringBefore('|').toLongOrNull() ?: return null
            val key = entry.substringAfter('|', "")
            return if (key.isEmpty()) null else key to until
        }
    }
}
