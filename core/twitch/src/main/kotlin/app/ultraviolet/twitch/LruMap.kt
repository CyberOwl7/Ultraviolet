package app.ultraviolet.twitch

/** A map that keeps the [max] most recently used entries (reading one counts as using it). Not thread-safe. */
class LruMap<K, V>(private val max: Int) : LinkedHashMap<K, V>(16, 0.75f, true) {
    override fun removeEldestEntry(eldest: MutableMap.MutableEntry<K, V>?): Boolean = size > max
}
