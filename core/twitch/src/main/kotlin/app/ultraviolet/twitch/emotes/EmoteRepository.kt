package app.ultraviolet.twitch.emotes

import app.ultraviolet.twitch.catching
import app.ultraviolet.twitch.orElse
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import java.util.concurrent.ConcurrentHashMap

/** One provider's emote set as kept on disk between launches, with what is needed to ask "changed since?". */
@Serializable
data class StoredEmoteSet(val emotes: List<Emote>, val savedAt: Long, val validators: Validators = Validators.None)

/**
 * Where [EmoteRepository] keeps emote sets between launches (the app stores them as files in its cache folder).
 * [key] is "<provider>:<channel id|global>". Implementations must not throw for a missing or broken entry.
 */
interface EmoteSetStore {
    suspend fun read(key: String): StoredEmoteSet?
    suspend fun write(key: String, set: StoredEmoteSet)
}

/**
 * Loads and caches third-party emotes: the global sets once for the whole app and each channel's sets, all
 * re-fetched only when older than [maxAgeMs] (30 min). A failed fetch keeps whatever was loaded before and is
 * retried after [retryMs], so a provider being down neither empties chat nor gets hammered.
 *
 * With a [store], sets also survive restarts: a channel opened again shows its emotes from disk at once
 * ([cachedIndex]) while the network copy is checked. Re-checks are conditional where the service allows it (BTTV,
 * FFZ answer 304 Not Modified), so an unchanged set costs a few hundred bytes instead of the whole list.
 *
 * Fetches of the same set are serialized, so opening a channel twice at once fetches it once.
 */
class EmoteRepository(
    private val sources: List<EmoteSource>,
    private val now: () -> Long = System::currentTimeMillis,
    private val maxAgeMs: Long = 30 * 60_000L,
    private val retryMs: Long = 2 * 60_000L,
    private val store: EmoteSetStore? = null,
) {
    private class Entry(val emotes: List<Emote>, val loadedAt: Long, val failed: Boolean, val validators: Validators)

    private val cache = ConcurrentHashMap<String, Entry>()
    private val locks = ConcurrentHashMap<String, Mutex>()

    /** The emotes of [enabled] providers for the channel [channelId] (globals only when null), all loaded in parallel. */
    suspend fun index(channelId: String?, enabled: Set<EmoteProvider>): EmoteIndex = coroutineScope {
        val active = sources.filter { it.provider in enabled }
        val jobs = active.map { source -> async { load(source, null) } } +
            if (channelId == null) emptyList() else active.map { source -> async { load(source, channelId) } }
        val results = jobs.awaitAll()
        EmoteIndex(results.map { it.first }, results.filter { it.second }.map { it.first.provider }.toSet())
    }

    /**
     * What is already known for [channelId] without any network: in memory, else from disk. Null when nothing at
     * all is known for the channel itself (globals alone don't count).
     */
    suspend fun cachedIndex(channelId: String, enabled: Set<EmoteProvider>): EmoteIndex? {
        val active = sources.filter { it.provider in enabled }
        val channelSets = active.mapNotNull { s -> known(key(s.provider, channelId))?.let { EmoteSet(s.provider, true, it.emotes) } }
        if (channelSets.isEmpty()) return null
        val globalSets = active.mapNotNull { s -> known(key(s.provider, null))?.let { EmoteSet(s.provider, false, it.emotes) } }
        return EmoteIndex(channelSets + globalSets)
    }

    /** What changed in one set when it was checked again (see [revalidate]). */
    data class Revalidation(val set: EmoteSet, val changed: Boolean, val failed: Boolean)

    /**
     * Checks the sets of [channelId] (globals when null) against the services now, whatever their age: for
     * background re-checks. Uses the stored validators (304 = unchanged); for services without them the emote IDs
     * are compared. Updates memory and disk.
     */
    suspend fun revalidate(channelId: String?, enabled: Set<EmoteProvider>): List<Revalidation> =
        sources.filter { it.provider in enabled }.map { source ->
            val key = key(source.provider, channelId)
            locks.getOrPut(key) { Mutex() }.withLock {
                val before = known(key)
                val after = fetch(source, channelId, before)
                cache[key] = after
                val changed = !after.failed && (before == null || before.emotes.map { it.key } != after.emotes.map { it.key })
                Revalidation(EmoteSet(source.provider, channelId != null, after.emotes), changed, after.failed)
            }
        }

    /** [channelId]'s set of [provider] changed live: what is kept for the next time its chat opens follows. */
    fun changed(channelId: String, provider: EmoteProvider, change: (List<Emote>) -> List<Emote>) {
        cache.computeIfPresent(key(provider, channelId)) { _, e -> Entry(change(e.emotes), e.loadedAt, e.failed, e.validators) }
    }

    /** One set; the Boolean is true when this fetch failed (the set may still hold older emotes). */
    private suspend fun load(source: EmoteSource, channelId: String?): Pair<EmoteSet, Boolean> {
        val key = key(source.provider, channelId)
        val entry = locks.getOrPut(key) { Mutex() }.withLock {
            val cached = known(key)
            if (cached != null && now() - cached.loadedAt < if (cached.failed) retryMs else maxAgeMs) return@withLock cached
            fetch(source, channelId, cached).also { cache[key] = it }
        }
        return EmoteSet(source.provider, channel = channelId != null, entry.emotes) to entry.failed
    }

    private suspend fun fetch(source: EmoteSource, channelId: String?, cached: Entry?): Entry {
        val time = now()
        return catching {
            when (val result = source.fetchIfChanged(channelId, cached?.validators?.takeUnless { it.isEmpty })) {
                Fetched.NotModified -> Entry(cached?.emotes.orEmpty(), time, failed = false, cached?.validators ?: Validators.None)
                is Fetched.Fresh -> Entry(result.emotes, time, failed = false, result.validators)
            }.also { store?.write(key(source.provider, channelId), StoredEmoteSet(it.emotes, time, it.validators)) }
        }.orElse { _ ->
            Entry(cached?.emotes.orEmpty(), time, failed = true, cached?.validators ?: Validators.None)
        }
    }

    /** The entry in memory, else the one on disk (which then counts from when it was saved). */
    private suspend fun known(key: String): Entry? = cache[key] ?: store?.let { s ->
        val stored = catching { s.read(key) }.getOrNull() ?: return@let null
        Entry(stored.emotes, stored.savedAt, failed = false, stored.validators).also { cache.putIfAbsent(key, it) }
    }

    private fun key(provider: EmoteProvider, channelId: String?) = "${provider.name}:${channelId ?: "global"}"
}
