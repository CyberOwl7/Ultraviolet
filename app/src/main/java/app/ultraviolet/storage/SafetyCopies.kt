package app.ultraviolet.storage

import app.ultraviolet.backup.SettingsBackup
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStream
import java.util.zip.ZipFile
import kotlin.math.abs

/**
 * The copies of its data the app keeps on the phone (`files/copies`), each a backup file as SettingsBackup writes it:
 * one a day, and one before a logout or a restore. What a bug, a damaged file or a wrong tap takes away is still in
 * them: Settings › Backup & restore puts one back, and a damaged settings file is replaced from the newest one that
 * has it (see guardedDataStore). Numbered, as the phone's clock may be wrong. Plain JVM file work.
 */
class SafetyCopies(private val dir: File) {
    enum class Reason { Daily, Restore, Logout }

    data class Copy(val number: Int, val atMs: Long, val reason: Reason, val file: File)

    /** Newest first. */
    fun list(): List<Copy> = dir.listFiles().orEmpty().mapNotNull(::parse).sortedByDescending { it.number }

    /** Whether a day has passed since the last daily copy (or the clock was set back since). */
    fun due(now: Long): Boolean = list().firstOrNull { it.reason == Reason.Daily }.let { it == null || abs(now - it.atMs) >= DAILY_MS }

    /**
     * Makes a copy with what [write] puts in it (leaving the stream open), then drops the ones no longer needed. A daily
     * one that says the same as the last isn't kept twice. Throws when it couldn't be written whole; nothing is left then.
     */
    @Synchronized
    fun add(reason: Reason, now: Long, write: (OutputStream) -> Unit): Copy {
        dir.mkdirs()
        val fresh = File(dir, "copy.tmp")
        try {
            FileOutputStream(fresh).use { out ->
                write(out)
                out.fd.sync()
            }
            val before = list()
            val newest = before.firstOrNull()
            if (reason == Reason.Daily && newest?.reason == Reason.Daily && contents(newest.file) == contents(fresh)) {
                // Named anew, so that it counts as today's.
                val again = newest.copy(atMs = now, file = File(dir, name(newest.number, now, newest.reason)))
                SafeFile.replace(newest.file, again.file)
                return again
            }
            val number = (newest?.number ?: 0) + 1
            val copy = Copy(number, now, reason, File(dir, name(number, now, reason)))
            SafeFile.replace(fresh, copy.file)
            val keep = keep(listOf(copy) + before).toSet()
            before.filter { it !in keep }.forEach { it.file.delete() }
            return copy
        } finally {
            fresh.delete()
        }
    }

    /**
     * What [read] makes of [entry] in the newest copy that has it in a readable state. With [account] (for an entry about an
     * account), only copies made with that one in use, or that don't say.
     */
    fun <T : Any> newest(entry: String, account: String? = null, read: (ByteArray) -> T?): T? = list().firstNotNullOfOrNull { copy ->
        runCatching {
            ZipFile(copy.file).use { zip ->
                if (account != null) {
                    val manifest = zip.getEntry(SettingsBackup.MANIFEST)?.let { e -> zip.getInputStream(e).use { it.readBytes() } }?.decodeToString()
                    if (manifest?.let(SettingsBackup::accountIn).let { it != null && it != account }) return@firstNotNullOfOrNull null
                }
                zip.getEntry(entry)?.let { e -> read(zip.getInputStream(e).use { it.readBytes() }) }
            }
        }.getOrNull()
    }

    @Synchronized
    fun clear() {
        dir.listFiles().orEmpty().forEach { it.delete() }
    }

    /** What is in a copy, by entry; the manifest, with its date, left out. */
    private fun contents(file: File): Map<String, Long> = runCatching {
        ZipFile(file).use { zip -> zip.entries().asSequence().filter { '/' in it.name }.associate { it.name to it.crc } }
    }.getOrDefault(emptyMap())

    private fun name(number: Int, atMs: Long, reason: Reason) = "%06d-%d-%s.zip".format(java.util.Locale.ROOT, number, atMs, reason.name.lowercase())

    private fun parse(file: File): Copy? {
        val m = NAME.matchEntire(file.name) ?: return null
        val reason = Reason.entries.firstOrNull { it.name.lowercase() == m.groupValues[3] } ?: return null
        return Copy(m.groupValues[1].toIntOrNull() ?: return null, m.groupValues[2].toLongOrNull() ?: return null, reason, file)
    }

    companion object {
        private const val DAILY_MS = 20 * 60 * 60_000L
        private const val WEEK_MS = 7 * 24 * 60 * 60_000L
        private val NAME = Regex("(\\d+)-(\\d+)-([a-z]+)\\.zip")

        /**
         * Of [copies], newest first: the last three daily ones, one for each of the last four weeks that have any (what
         * went missing isn't always noticed the same day), and the last three made before a logout or a restore.
         */
        fun keep(copies: List<Copy>): List<Copy> {
            val (daily, others) = copies.partition { it.reason == Reason.Daily }
            return (daily(daily) { it.atMs } + others.take(3)).distinct()
        }

        /** The daily ones of [keep], also for the backups in a folder (backup/FolderCopies). */
        fun <T> daily(copies: List<T>, atMs: (T) -> Long): List<T> =
            (copies.take(3) + copies.distinctBy { atMs(it) / WEEK_MS }.take(4)).distinct()
    }
}
