package app.ultraviolet.emotes

import android.content.Context
import app.ultraviolet.twitch.TwitchJson
import app.ultraviolet.twitch.emotes.EmoteSetStore
import app.ultraviolet.twitch.emotes.StoredEmoteSet
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Emote sets on disk (one JSON file per provider and channel in the cache folder), so a channel opened again shows
 * its 7TV/BTTV/FFZ emotes before the network answers, and the background job can tell what changed. A cache: files
 * not used for [MAX_AGE_MS] are deleted, and Android may clear the folder at any time.
 */
class EmoteSetFiles(context: Context) : EmoteSetStore {
    private val dir = File(context.cacheDir, "emote_sets")
    @Volatile private var pruned = false

    override suspend fun read(key: String): StoredEmoteSet? = withContext(Dispatchers.IO) {
        prune()
        val file = file(key)
        if (!file.isFile) return@withContext null
        runCatching { TwitchJson.decodeFromString(StoredEmoteSet.serializer(), file.readText()) }.getOrNull()
    }

    override suspend fun write(key: String, set: StoredEmoteSet) = withContext(Dispatchers.IO) {
        runCatching {
            dir.mkdirs()
            val tmp = File(dir, "${file(key).name}.tmp")
            tmp.writeText(TwitchJson.encodeToString(StoredEmoteSet.serializer(), set))
            if (!tmp.renameTo(file(key))) tmp.delete()
        }
        Unit
    }

    private fun file(key: String) = File(dir, key.replace(NOT_IN_FILE_NAMES, "_") + ".json")

    private fun prune() {
        if (pruned) return
        pruned = true
        val cutoff = System.currentTimeMillis() - MAX_AGE_MS
        dir.listFiles()?.filter { it.lastModified() < cutoff }?.forEach { it.delete() }
    }

    private companion object {
        const val MAX_AGE_MS = 30L * 24 * 60 * 60_000
        val NOT_IN_FILE_NAMES = Regex("[^A-Za-z0-9_-]")
    }
}
