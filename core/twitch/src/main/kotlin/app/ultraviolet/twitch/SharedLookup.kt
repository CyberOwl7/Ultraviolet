package app.ultraviolet.twitch

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async

/**
 * One lookup per key, shared between the callers that ask for it at about the same time: a call while one is under
 * way waits for that one, and a call within [ttlMs] of a finished one gets its answer. A failure isn't kept: every
 * caller waiting gets it, and the next call asks again. The lookups run in [scope] (give it a SupervisorJob), so a
 * caller that gives up doesn't cancel them for the others.
 */
class SharedLookup<K, V>(
    private val scope: CoroutineScope,
    private val ttlMs: Long,
    private val clock: () -> Long = System::currentTimeMillis,
    private val fetch: suspend (K) -> V,
) {
    private inner class Entry(key: K) {
        /** When the lookup answered; null while under way or when it failed. */
        @Volatile var doneAt: Long? = null
        val value: Deferred<V> = scope.async { fetch(key).also { doneAt = clock() } }

        fun usable(now: Long) = !value.isCompleted || doneAt?.let { now - it < ttlMs } == true
    }

    private val entries = HashMap<K, Entry>()

    suspend fun get(key: K): V {
        val entry = synchronized(entries) {
            val now = clock()
            entries.values.removeAll { !it.usable(now) }
            entries.getOrPut(key) { Entry(key) }
        }
        return entry.value.await()
    }
}
