package app.ultraviolet.backup

import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * Settings › Backup & restore. Android backups are off for this app (the login is encrypted with a Keystore key a
 * restore can't bring back), so a reinstall or a new phone started from nothing. This saves the app's settings and
 * lists to one file the user keeps (a zip of its DataStore files) and puts them back from it.
 *
 * - Exported: every DataStore in `files/datastore` except [NEVER] (logins and tokens, caches). Values encrypted
 *   with the Keystore key (the token proxy and OBS passwords) travel along but read as empty on another install.
 * - Restored in two steps, as DataStores can't be swapped under the app: [stage] checks the file and unpacks it
 *   into `files/restore_pending`; once the user confirms, that folder becomes `files/restore`, the app restarts,
 *   and [applyStaged] (first thing in `UltravioletApp.onCreate`, before any DataStore is opened) moves those
 *   files into place. Files not in the backup stay as they are.
 *
 * Plain JVM file work (unit-tested); the screen does the Android parts (pick a file, restart).
 */
object SettingsBackup {
    const val MANIFEST = "ultraviolet-backup.txt"
    const val FORMAT = 1
    private const val DIR = "datastore/"
    private const val SUFFIX = ".preferences_pb"
    private const val MAX_FILE_BYTES = 8L * 1024 * 1024

    /**
     * DataStores never exported or restored: logins, tokens and other secrets, and caches. Also the user scripts
     * (Settings › Scripts): they run inside twitch.tv pages where the user is signed in, so a backup file passed
     * around could otherwise carry in script lists that read the twitch.tv login. Schedule reminders neither: their
     * notifications are WorkManager jobs, which a restore doesn't bring, so restored ones would show set and never come.
     */
    val NEVER = setOf("session", "web_session", "tv_session", "pending_login", "integrity_test", "live_seen", "update_token", "user_scripts", "schedule_reminders")

    /** Whether DataStore file [name] (e.g. "playback.preferences_pb") belongs in a backup. */
    fun included(name: String): Boolean =
        name.endsWith(SUFFIX) && name.removeSuffix(SUFFIX).let { it.isNotEmpty() && it !in NEVER && SAFE.matches(it) }

    /** Writes the backup of [dataStoreDir] to [out]; returns the DataStores saved. */
    fun export(dataStoreDir: File, out: OutputStream, appVersion: String, now: Long = System.currentTimeMillis()): List<String> {
        val files = dataStoreDir.listFiles().orEmpty().filter { it.isFile && included(it.name) }.sortedBy { it.name }
        ZipOutputStream(out).use { zip ->
            zip.putNextEntry(ZipEntry(MANIFEST))
            zip.write("format=$FORMAT\napp=$appVersion\ncreated=$now\n".toByteArray())
            zip.closeEntry()
            files.forEach { f ->
                zip.putNextEntry(ZipEntry(DIR + f.name))
                f.inputStream().use { it.copyTo(zip) }
                zip.closeEntry()
            }
        }
        return files.map { it.name.removeSuffix(SUFFIX) }
    }

    sealed interface StageResult {
        data class Ok(val stores: List<String>) : StageResult
        /** Not an Ultraviolet backup, or from a newer format. */
        data object NotABackup : StageResult
        data object Empty : StageResult
    }

    /**
     * Checks the backup in [input] and unpacks its DataStores into [stagingDir] (emptied first), for [applyStaged]
     * at the next start. Entries outside `datastore/`, excluded ones and oversized ones are skipped. A file that
     * can't be read to its end throws and leaves nothing in [stagingDir].
     */
    fun stage(input: InputStream, stagingDir: File): StageResult {
        stagingDir.deleteRecursively()
        stagingDir.mkdirs()
        var manifest = false
        val stores = mutableListOf<String>()
        try {
            ZipInputStream(input).use { zip ->
                while (true) {
                    val e = zip.nextEntry ?: break
                    when {
                        e.isDirectory -> Unit
                        e.name == MANIFEST -> {
                            val text = zip.readBytes().take(4096).toByteArray().decodeToString()
                            val format = Regex("format=(\\d+)").find(text)?.groupValues?.get(1)?.toIntOrNull()
                            manifest = format != null && format <= FORMAT
                        }
                        e.name.startsWith(DIR) && included(e.name.removePrefix(DIR)) -> {
                            val name = e.name.removePrefix(DIR)
                            val target = File(stagingDir, name)
                            var size = 0L
                            target.outputStream().use { o ->
                                val buf = ByteArray(16 * 1024)
                                while (true) {
                                    val n = zip.read(buf)
                                    if (n < 0) break
                                    size += n
                                    if (size > MAX_FILE_BYTES) break
                                    o.write(buf, 0, n)
                                }
                            }
                            if (size > MAX_FILE_BYTES) target.delete() else stores += name.removeSuffix(SUFFIX)
                        }
                    }
                    zip.closeEntry()
                }
            }
        } catch (e: Exception) {
            // A file that breaks off halfway: what was unpacked before that must not stay behind as a restore.
            stagingDir.deleteRecursively()
            throw e
        }
        if (!manifest) {
            stagingDir.deleteRecursively()
            return StageResult.NotABackup
        }
        if (stores.isEmpty()) {
            stagingDir.deleteRecursively()
            return StageResult.Empty
        }
        return StageResult.Ok(stores.sorted())
    }

    /** Moves staged DataStores into [dataStoreDir] (replacing those files); returns how many. Run before any DataStore opens. */
    fun applyStaged(stagingDir: File, dataStoreDir: File): Int {
        val staged = stagingDir.listFiles().orEmpty().filter { it.isFile && included(it.name) }
        if (staged.isEmpty()) {
            stagingDir.deleteRecursively()
            return 0
        }
        dataStoreDir.mkdirs()
        staged.forEach { f -> f.copyTo(File(dataStoreDir, f.name), overwrite = true) }
        stagingDir.deleteRecursively()
        return staged.size
    }

    private val SAFE = Regex("[a-z0-9_]{1,64}")
}
