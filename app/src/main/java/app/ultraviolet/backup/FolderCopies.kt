package app.ultraviolet.backup

import app.ultraviolet.storage.SafetyCopies
import kotlinx.serialization.Serializable
import java.io.ByteArrayInputStream
import java.io.IOException
import java.security.MessageDigest
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.zip.ZipInputStream

/** The folder the user picked for automatic backups. Everything may throw: it can be another app's (a cloud's). */
interface BackupFolder {
    data class Doc(val id: String, val name: String)

    fun list(): List<Doc>
    /** Makes an empty file and returns its ID. */
    fun create(name: String): String
    fun write(id: String, bytes: ByteArray)
    /** Null when it can't be read back now, which says nothing about what is in it. */
    fun read(id: String): ByteArray?
    fun delete(id: String)
}

/** What the app remembers of its automatic backups (`files/backup_folder.json`, in no backup: the access isn't either). */
@Serializable
data class FolderState(
    /** The folder's tree URI; null: off. */
    val folder: String? = null,
    /** Names this install's files. Those of another phone, or from before a reinstall, are never deleted. */
    val tag: String = "",
    /** That of the last file; they are ordered by it, as the phone's clock may be wrong. */
    val number: Int = 0,
    /** When the folder last had everything: a file was saved, or nothing had changed since the last. */
    val savedAt: Long? = null,
    /** What is in the last file, and which one it is. */
    val digest: String? = null,
    val last: String? = null,
    /** A file being written: what is left of it when the app is closed halfway goes at the next try. */
    val unfinished: String? = null,
    val problem: Problem? = null,
    val failingSince: Long? = null,
    /** The user was notified of this problem. */
    val told: Boolean = false,
) {
    @Serializable
    enum class Problem {
        /** The folder is gone, its app is, or the access to it. */
        NoFolder,
        NotSaved,
    }

    fun due(now: Long): Boolean = folder != null && (problem != null || savedAt == null || kotlin.math.abs(now - savedAt) >= DAY_MS)

    fun failed(problem: Problem, now: Long) = copy(problem = problem, failingSince = failingSince ?: now)
}

/** A little less than a day, so the time of day doesn't creep. */
private const val DAY_MS = 20 * 60 * 60_000L

/** The files in the folder: writing one, and which ones go. Plain JVM. */
object FolderCopies {
    data class Entry(val id: String, val atMs: Long, val tag: String, val number: Int)

    private val STAMP = DateTimeFormatter.ofPattern("uuuu-MM-dd-HHmm")
    // A folder's app may add " (1)" to a name.
    private val NAME = Regex("ultraviolet-auto-(\\d{4}-\\d\\d-\\d\\d-\\d{4})-([a-z0-9]+)-(\\d+)(?: ?\\(\\d+\\))?\\.zip")

    fun name(now: Long, tag: String, number: Int, zone: ZoneId = ZoneId.systemDefault()): String =
        "ultraviolet-auto-${STAMP.withZone(zone).format(Instant.ofEpochMilli(now))}-$tag-$number.zip"

    fun parse(doc: BackupFolder.Doc, zone: ZoneId = ZoneId.systemDefault()): Entry? {
        val (stamp, tag, number) = NAME.matchEntire(doc.name)?.destructured ?: return null
        val at = runCatching { LocalDateTime.parse(stamp, STAMP).atZone(zone).toInstant().toEpochMilli() }.getOrNull() ?: return null
        return Entry(doc.id, at, tag, number.toIntOrNull() ?: return null)
    }

    /**
     * Saves [backup] (a backup file's contents) unless the last file says the same and is still there, checks it, and only
     * then deletes this install's own files that are no longer needed ([SafetyCopies.daily]). [remember] stores the
     * state along the way. Throws when it didn't work; the files from before are all there then.
     */
    fun save(folder: BackupFolder, state: FolderState, backup: ByteArray, now: Long, remember: (FolderState) -> Unit): FolderState {
        var s = state
        s.unfinished?.let { id ->
            runCatching { folder.delete(id) }
            s = s.copy(unfinished = null)
        }
        val digest = digest(backup)
        if (digest == s.digest && folder.list().any { it.id == s.last }) return s.saved(now).also(remember)

        val number = s.number + 1
        val id = folder.create(name(now, s.tag, number))
        s = s.copy(number = number, unfinished = id)
        remember(s)
        val written = try {
            folder.write(id, backup)
            folder.read(id)
        } catch (e: Exception) {
            runCatching { folder.delete(id) }
            throw e
        }
        if (written != null && !written.contentEquals(backup)) {
            runCatching { folder.delete(id) }
            throw IOException("The file didn't come out whole")
        }
        s = s.copy(unfinished = null, digest = digest, last = id).saved(now)
        remember(s)
        // One that couldn't be read back may be no good: nothing goes for it.
        if (written != null) runCatching {
            val mine = folder.list().mapNotNull(::parse).filter { it.tag == s.tag }.sortedByDescending { it.number }
            val keep = SafetyCopies.daily(mine) { it.atMs }.toSet()
            mine.filter { it !in keep && it.id != id }.forEach { runCatching { folder.delete(it.id) } }
        }
        return s
    }

    private fun FolderState.saved(now: Long) = copy(savedAt = now, problem = null, failingSince = null, told = false)

    /** Of what is in a backup file; the manifest, with its date, left out. */
    private fun digest(backup: ByteArray): String {
        val sha = MessageDigest.getInstance("SHA-256")
        ZipInputStream(ByteArrayInputStream(backup)).use { zip ->
            while (true) {
                val e = zip.nextEntry ?: break
                if ('/' !in e.name) continue
                val bytes = zip.readBytes()
                sha.update("${e.name}\n${bytes.size}\n".toByteArray())
                sha.update(bytes)
            }
        }
        return sha.digest().joinToString("") { "%02x".format(it) }
    }
}
