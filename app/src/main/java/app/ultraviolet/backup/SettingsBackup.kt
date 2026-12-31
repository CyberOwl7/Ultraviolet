package app.ultraviolet.backup

import androidx.datastore.preferences.core.Preferences
import app.ultraviolet.mod.NoteCopy
import app.ultraviolet.session.ParkedAccounts
import app.ultraviolet.stats.WatchLog
import app.ultraviolet.storage.SafeFile
import app.ultraviolet.storage.readPreferences
import app.ultraviolet.storage.writePreferences
import kotlinx.serialization.json.Json
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * Settings › Backup & restore. Android backups are off for this app (the login is encrypted with a Keystore key a
 * restore can't bring back), so a reinstall or a new phone started from nothing. This saves the app's settings and
 * lists to one file (a zip of its DataStore files and the [EXTRAS]) and puts them back from it. The user keeps such a file
 * wherever they like; the app also keeps some itself, on the phone (storage/SafetyCopies),
 * and saves one a day to a folder the user picked ([FolderBackups]).
 *
 * - In it: every DataStore in `files/datastore` except [NEVER] (logins and tokens, caches), the moderation notes, the
 *   watch time and where videos were left. Values encrypted with the Keystore key (the token proxy and OBS passwords)
 *   travel along but read as empty on another install.
 * - Restored in two steps, as DataStores can't be swapped under the app: [stage] checks the file and unpacks it
 *   into `files/restore_pending`; once the user confirms, that folder becomes `files/restore`, the app restarts,
 *   and [PhoneBackup.atStart] (first thing in `UltravioletApp.onCreate`, before any DataStore is opened) puts those
 *   files into place with [applyStaged]. Files not in the backup stay as they are.
 *
 * Plain JVM file work (unit-tested); the screen does the Android parts (pick a file, restart).
 */
object SettingsBackup {
    const val MANIFEST = "ultraviolet-backup.txt"
    const val FORMAT = 1
    private const val ACCOUNT = "account="
    private const val DIR = "datastore/"
    private const val PREFS_DIR = "prefs/"
    private const val SUFFIX = ".preferences_pb"
    private const val MAX_FILE_BYTES = 8L * 1024 * 1024
    /** A backup has one small entry per DataStore; a file with far more, or far bigger, isn't one. */
    private const val MAX_ENTRIES = 200
    private const val MAX_TOTAL_BYTES = 32L * 1024 * 1024
    private const val MAX_MANIFEST_BYTES = 4096

    /** Logins, tokens and other secrets: never in any copy, on the phone or off it. */
    private val LOGINS = setOf("session", "web_session", "tv_session", "pending_login", "integrity_test", "update_token")

    /**
     * DataStores never in a backup file, nor taken from one: the logins and caches. Also the user scripts
     * (Settings › Scripts): they run inside twitch.tv pages where the user is signed in, so a backup file passed
     * around could otherwise carry in script lists that read the twitch.tv login. Schedule reminders neither: their
     * notifications are WorkManager jobs, which a restore doesn't bring, so restored ones would show set and never come.
     */
    val NEVER = LOGINS + setOf("live_seen", "user_scripts", REMINDERS)
    private const val REMINDERS = "schedule_reminders"

    /**
     * What the user agreed to on the phone the backup is from, by store: other people's servers in the path of the
     * streams. A file doesn't answer that for them (it may come from someone else): these are off after a restore,
     * their addresses filled in.
     */
    private val ASK_AGAIN = mapOf("settings" to setOf("proxy_risk_accepted"), "playback" to setOf("token_proxy"))

    /**
     * Notes about the moment they were made, by store: who was live at the last check. Put back on another day, everything
     * live then would be announced as having just started. (Without it the next check only notes who is live.)
     */
    private val MOMENTARY = mapOf("settings" to setOf("known_live_ids"))

    const val WATCH_TIME = "files/watch_time.json"
    const val MOD_NOTES = "files/mod_notes.json"

    /** SharedPreferences in a backup: videos to continue and where each was left, night mode, the grids' sizes. */
    val PREFS = listOf("continue_watching", "video_positions", "night_mode", "grid_zoom")

    /** The account a backup says it was made with, by its [manifest]. */
    fun accountIn(manifest: String): String? = manifest.lineSequence().firstOrNull { it.startsWith(ACCOUNT) }?.removePrefix(ACCOUNT)

    fun prefsEntry(name: String) = "$PREFS_DIR$name.json"

    private val json = Json { ignoreUnknownKeys = true }

    /** What a backup holds besides DataStores, by entry, with the check that it can be read. */
    private val EXTRAS: Map<String, (ByteArray) -> Boolean> = mapOf<String, (ByteArray) -> Boolean>(
        WATCH_TIME to { b -> runCatching { json.decodeFromString<WatchLog>(b.decodeToString()) }.isSuccess },
        MOD_NOTES to { b -> NoteCopy.decode(b) != null },
    ) + PREFS.associate { prefsEntry(it) to { b: ByteArray -> PrefsJson.decode(b) != null } }

    /** Whether DataStore file [name] (e.g. "playback.preferences_pb") belongs in a backup; [onPhone]: in one that stays there. */
    fun included(name: String, onPhone: Boolean = false): Boolean =
        name.endsWith(SUFFIX) && name.removeSuffix(SUFFIX).let { it.isNotEmpty() && it !in (if (onPhone) LOGINS else NEVER) && SAFE.matches(it) }

    /** Whether a restore puts that file back. */
    private fun restored(name: String, onPhone: Boolean) = included(name, onPhone) && name != REMINDERS + SUFFIX

    /**
     * Writes the backup of [dataStoreDir] and the [extras] (by entry) to [out], and leaves that open; returns what was
     * saved. Files that can't be read any more are left out: they are no use in a backup.
     */
    fun export(
        dataStoreDir: File,
        out: OutputStream,
        appVersion: String,
        now: Long = System.currentTimeMillis(),
        extras: Map<String, ByteArray> = emptyMap(),
        onPhone: Boolean = false,
        /** User ID of the account in use, noted in it. */
        account: String? = null,
    ): List<String> {
        val stores = dataStoreDir.listFiles().orEmpty().filter { it.isFile && included(it.name, onPhone) }.sortedBy { it.name }
            .mapNotNull { f ->
                val bytes = f.readBytes()
                readPreferences(bytes)?.let { f.name to bytes.without(it, MOMENTARY[f.name.removeSuffix(SUFFIX)].orEmpty()) }
            }
        val others = extras.filter { (entry, bytes) -> EXTRAS[entry]?.invoke(bytes) == true }
        val zip = ZipOutputStream(out)
        fun put(entry: String, bytes: ByteArray) {
            zip.putNextEntry(ZipEntry(entry))
            zip.write(bytes)
            zip.closeEntry()
        }
        put(MANIFEST, ("format=$FORMAT\napp=$appVersion\ncreated=$now\n" + account?.let { "$ACCOUNT$it\n" }.orEmpty()).toByteArray())
        stores.forEach { (name, bytes) -> put(DIR + name, bytes) }
        others.forEach { (entry, bytes) -> put(entry, bytes) }
        zip.finish()
        zip.flush()
        return stores.map { (name, _) -> name.removeSuffix(SUFFIX) } + others.keys
    }

    sealed interface StageResult {
        /**
         * [damaged]: how many parts of it can't be read, or don't fit this app; they are left out. [otherAccount]: so were
         * parts about another account than the one in use.
         */
        data class Ok(val parts: List<String>, val damaged: Int = 0, val otherAccount: Boolean = false) : StageResult
        /** Not an Ultraviolet backup, or from a newer format. */
        data object NotABackup : StageResult
        data object Empty : StageResult
    }

    /**
     * Checks the backup in [input] and unpacks it into [stagingDir] (emptied first), for [applyStaged]
     * at the next start. Entries a backup doesn't have, excluded ones and oversized ones are skipped, and so is what the
     * app couldn't read afterwards: a settings file that isn't one, or whose values are of another kind than those
     * [current] (the app's DataStores) has. It would stop the app at every start. A file that
     * can't be read to its end, or holds far more than a backup does, throws and leaves nothing in [stagingDir].
     * [onPhone]: one of the app's own copies. [account]: the one in use; another one's streaks, watch stats and the like
     * don't take the place of its own.
     */
    fun stage(input: InputStream, stagingDir: File, current: File? = null, onPhone: Boolean = false, account: String? = null): StageResult {
        stagingDir.deleteRecursively()
        stagingDir.mkdirs()
        var manifest = false
        var entries = 0
        var total = 0L
        var damaged = 0
        var others = false
        var otherAccount = false
        val parts = mutableListOf<String>()
        try {
            ZipInputStream(input).use { zip ->
                while (true) {
                    val e = zip.nextEntry ?: break
                    if (++entries > MAX_ENTRIES || total > MAX_TOTAL_BYTES) throw IOException("Too much in this file for a backup")
                    val name = e.name.removePrefix(DIR)
                    val store = e.name.startsWith(DIR) && restored(name, onPhone)
                    when {
                        e.isDirectory -> Unit
                        e.name == MANIFEST -> {
                            // Never more than that of it: a small zip can unpack to gigabytes.
                            val text = zip.upTo(MAX_MANIFEST_BYTES).decodeToString()
                            val format = Regex("format=(\\d+)").find(text)?.groupValues?.get(1)?.toIntOrNull()
                            manifest = format != null && format <= FORMAT
                            others = account != null && accountIn(text).let { it != null && it != account }
                        }
                        others && ParkedAccounts.belongsToAccount(e.name) -> otherAccount = true
                        store || e.name in EXTRAS -> {
                            val raw = zip.upTo(MAX_FILE_BYTES.toInt() + 1)
                            total += raw.size
                            val bytes = when {
                                raw.size > MAX_FILE_BYTES -> null
                                store -> readable(name, raw, current?.let { File(it, name) }, onPhone)
                                else -> raw.takeIf(EXTRAS.getValue(e.name))
                            }
                            if (bytes == null) {
                                damaged++
                            } else {
                                val target = File(stagingDir, e.name)
                                target.parentFile?.mkdirs()
                                SafeFile.writeWhole(target, bytes)
                                parts += if (store) name.removeSuffix(SUFFIX) else e.name
                            }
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
        val result = when {
            !manifest -> StageResult.NotABackup
            parts.isEmpty() -> StageResult.Empty
            else -> StageResult.Ok(parts.sorted(), damaged, otherAccount)
        }
        if (result !is StageResult.Ok) stagingDir.deleteRecursively()
        return result
    }

    /** At most [max] bytes of the entry (or stream) being read. */
    private fun InputStream.upTo(max: Int): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(16 * 1024)
        while (out.size() < max) {
            val n = read(buf, 0, minOf(buf.size, max - out.size()))
            if (n < 0) break
            out.write(buf, 0, n)
        }
        return out.toByteArray()
    }

    /** Settings file [name] of a backup as it may go in place of [now]; null when it may not. */
    private fun readable(name: String, bytes: ByteArray, now: File?, onPhone: Boolean): ByteArray? {
        val prefs = readPreferences(bytes) ?: return null
        val mine = now?.takeIf { it.isFile }?.let { readPreferences(it.readBytes()) }?.asMap().orEmpty()
        if (prefs.asMap().any { (key, value) -> mine[key]?.let { kind(it) != kind(value) } == true }) return null
        val askAgain = if (onPhone) emptySet() else ASK_AGAIN[name.removeSuffix(SUFFIX)].orEmpty()
        return bytes.without(prefs, askAgain + MOMENTARY[name.removeSuffix(SUFFIX)].orEmpty())
    }

    /** This settings file, read as [prefs], without the values called [names]. */
    private fun ByteArray.without(prefs: Preferences, names: Set<String>): ByteArray {
        val gone = prefs.asMap().keys.filter { it.name in names }
        if (gone.isEmpty()) return this
        return writePreferences(prefs.toMutablePreferences().apply { gone.forEach { remove(it) } })
    }

    private fun kind(value: Any): Any = if (value is Set<*>) Set::class else value::class

    /**
     * Puts what [stage] unpacked in place in [filesDir], each file in one step; returns how many. SharedPreferences
     * go to [writePrefs]; moderation notes wait in [notesFile] until their database is open. With [exact], what
     * isn't in it goes (but for the logins). Run before any DataStore opens. Interrupted, it can be run again.
     */
    fun applyStaged(
        stagingDir: File,
        filesDir: File,
        exact: Boolean = false,
        writePrefs: (name: String, values: Map<String, Any>) -> Unit = { _, _ -> },
    ): Int {
        val stores = File(filesDir, "datastore").apply { mkdirs() }
        val staged = File(stagingDir, DIR).listFiles().orEmpty().filter { it.isFile && restored(it.name, onPhone = true) }
        if (exact) {
            val names = staged.map { it.name }.toSet()
            stores.listFiles().orEmpty().filter { restored(it.name, onPhone = true) && it.name !in names }.forEach { it.delete() }
            if (!File(stagingDir, WATCH_TIME).exists()) SafeFile(File(filesDir, "watch_time.json")).delete()
            PREFS.filterNot { File(stagingDir, prefsEntry(it)).exists() }.forEach { writePrefs(it, emptyMap()) }
            notesFile(filesDir).delete()
        }
        var count = staged.size
        staged.forEach { SafeFile.replace(it, File(stores, it.name)) }
        fun extra(entry: String, put: (File) -> Unit) = File(stagingDir, entry).takeIf { it.isFile }?.let { put(it); count++ }
        extra(WATCH_TIME) { SafeFile.replace(it, File(filesDir, it.name)) }
        extra(MOD_NOTES) { SafeFile.replace(it, notesFile(filesDir)) }
        PREFS.forEach { name -> extra(prefsEntry(name)) { f -> PrefsJson.decode(f.readBytes())?.let { writePrefs(name, it) } } }
        stagingDir.deleteRecursively()
        return count
    }

    /** Moderation notes to put back into their database (mod/ModNotesCopy). */
    fun notesFile(filesDir: File) = File(filesDir, "mod_notes_restored.json")

    private val SAFE = Regex("[a-z0-9_]{1,64}")
}
