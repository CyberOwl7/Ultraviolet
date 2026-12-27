package app.ultraviolet.translate

import app.ultraviolet.debug.DebugLog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.security.DigestInputStream
import java.security.MessageDigest
import java.util.zip.GZIPInputStream

/** The language files there are (assets/translate/models.json, made by scripts/translation.js): "es-en" -> its files. */
@Serializable
data class LanguageList(val baseUrl: String, val pairs: Map<String, List<Remote>>) {
    @Serializable
    data class Remote(val name: String, val path: String, val md5: String, val size: Long)

    /** Languages that can be translated from, English included. */
    val sources: Set<String> = pairs.keys.filter { it.endsWith("-$ENGLISH") }.mapTo(sortedSetOf()) { it.substringBefore('-') } + ENGLISH
    /** Languages that can be translated to, English included. */
    val targets: Set<String> = pairs.keys.filter { it.startsWith("$ENGLISH-") }.mapTo(sortedSetOf()) { it.substringAfter('-') } + ENGLISH

    /** The language to translate to for someone who reads [wanted]: English where there are no files for it. */
    fun target(wanted: String): String = if (wanted in targets) wanted else ENGLISH

    /** What takes [from] to [wanted]: one pair, or two through English. Null: can't be done; empty: the same language. */
    fun route(from: String, wanted: String): List<String>? {
        val to = target(wanted)
        return when {
            Languages.same(from, to) -> emptyList()
            from == ENGLISH -> listOf("$ENGLISH-$to")
            to == ENGLISH -> listOf("$from-$ENGLISH")
            else -> listOf("$from-$ENGLISH", "$ENGLISH-$to")
        }.takeIf { route -> route.all { it in pairs } }
    }

    /** What downloading [pair] takes, in bytes. */
    fun size(pair: String): Long = pairs[pair].orEmpty().sumOf { it.size }

    companion object {
        const val ENGLISH = "en"
        fun parse(json: String): LanguageList = Json.decodeFromString(serializer(), json)
    }
}

/** A language pair on the phone: its folder's name in [LanguageFiles.dir] and the files in it. */
data class LanguagePair(val key: String, val folder: String, val files: List<String>)

/**
 * The language files on the phone, in [dir]: one folder per pair, named after its version ("es-en@1a2b3c4d"), so a newer
 * list asks for the newer files. Each is checked against the list's hash and is only there once it is whole.
 */
class LanguageFiles(private val dir: File, private val http: OkHttpClient, val list: LanguageList) {
    private val writing = Mutex()

    private fun folder(pair: String): String? = list.pairs[pair]?.let { files -> "$pair@${files.first().md5.take(8)}" }

    /** [pair] when it is on the phone. */
    fun installed(pair: String): LanguagePair? {
        val folder = folder(pair)?.takeIf { File(dir, it).isDirectory } ?: return null
        return LanguagePair(pair, folder, list.pairs.getValue(pair).map { it.name })
    }

    /** The pairs on the phone and how much room each takes, in bytes. */
    fun all(): Map<String, Long> = dir.listFiles().orEmpty()
        .filter { it.isDirectory && !it.name.endsWith(PART) && installed(it.name.substringBefore('@')) != null }
        .associate { d -> d.name.substringBefore('@') to d.listFiles().orEmpty().sumOf { it.length() } }

    /** Gets [pair] unless it is there; [onBytes] is told what came in, as it comes. */
    suspend fun download(pair: String, onBytes: (Long) -> Unit) = writing.withLock {
        if (installed(pair) != null) return@withLock
        val files = list.pairs.getValue(pair)
        withContext(Dispatchers.IO) {
            removeNow(pair) // an older version, or what a download that was cut off left
            val part = File(dir, "$pair$PART")
            try {
                if (!part.mkdirs()) throw IOException("No folder for $pair")
                for (file in files) {
                    ensureActive()
                    runInterruptible { fetch(file, File(part, file.name), onBytes) }
                }
                if (!part.renameTo(File(dir, folder(pair)!!))) throw IOException("Couldn't put $pair in place")
                DebugLog.log(TAG, "Language files $pair downloaded")
            } finally {
                part.deleteRecursively()
            }
        }
    }

    suspend fun remove(pair: String) = writing.withLock { withContext(Dispatchers.IO) { removeNow(pair) } }

    private fun removeNow(pair: String) {
        dir.listFiles().orEmpty().filter { it.name.startsWith("$pair@") || it.name == "$pair$PART" }.forEach { it.deleteRecursively() }
    }

    private fun fetch(file: LanguageList.Remote, to: File, onBytes: (Long) -> Unit) {
        // Asked for as it is stored (a .gz file): OkHttp then leaves the unpacking to us, and the hash is of the .gz.
        val request = Request.Builder().url("${list.baseUrl}/${file.path}").header("Accept-Encoding", "gzip").build()
        http.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw IOException("${file.name}: HTTP ${response.code}")
            val hash = MessageDigest.getInstance("MD5")
            val counted = Counted(DigestInputStream(response.body.byteStream(), hash), onBytes)
            GZIPInputStream(counted, BUFFER).use { unpacked ->
                to.outputStream().use { out -> unpacked.copyTo(out, BUFFER) }
                // What may follow the packed data still belongs to the file.
                counted.readRest()
            }
            val got = hash.digest().joinToString("") { "%02x".format(it) }
            if (got != file.md5) throw IOException("${file.name} came damaged")
        }
    }

    private class Counted(input: java.io.InputStream, private val onBytes: (Long) -> Unit) : java.io.FilterInputStream(input) {
        override fun read(): Int = `in`.read().also { if (it >= 0) onBytes(1) }
        override fun read(b: ByteArray, off: Int, len: Int): Int = `in`.read(b, off, len).also { if (it > 0) onBytes(it.toLong()) }
        fun readRest() {
            val rest = ByteArray(BUFFER)
            do { val n = read(rest, 0, rest.size) } while (n >= 0)
        }
    }

    private companion object {
        const val TAG = "translate"
        const val PART = ".part"
        const val BUFFER = 64 * 1024
    }
}
