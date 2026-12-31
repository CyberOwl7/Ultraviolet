package app.ultraviolet.backup

import android.content.Context
import android.content.SharedPreferences
import app.ultraviolet.BuildConfig
import app.ultraviolet.storage.DamagedFiles
import app.ultraviolet.session.ParkedAccounts
import app.ultraviolet.storage.SafeFile
import app.ultraviolet.storage.SafetyCopies
import java.io.File
import java.io.OutputStream

/**
 * The parts of Settings › Backup & restore that work on the app's own files: what goes in a backup, the copies kept on
 * the phone, and putting a restore in place at the next start with a way back. Plain JVM file work apart from [of].
 */
class PhoneBackup(
    private val filesDir: File,
    private val appVersion: String,
    private val readPrefs: (name: String) -> Map<String, Any?>,
    private val writePrefs: (name: String, values: Map<String, Any>) -> Unit,
) {
    val stores = File(filesDir, "datastore")
    val copies = SafetyCopies(File(filesDir, "copies"))
    /** The account whose streaks, watch stats and the like are in use (session/ParkedAccounts). */
    val account: String? get() = ParkedAccounts.active(filesDir)
    /** Unpacked from the picked file, waiting for the user's yes. Nothing reads it at start. */
    val staging = File(filesDir, "restore_pending")
    /** What the next start puts in place: only a restore the user confirmed. */
    private val confirmed = File(filesDir, "restore")
    /** While a restore has yet to prove itself ([Trial]). */
    private val trial = File(filesDir, "restore_trial")

    /** The number of the copy made before a restore, and how often the app crashed since; written as "number crashes". */
    private data class Trial(val before: Int, val crashes: Int) {
        override fun toString() = "$before $crashes"
    }

    /** Writes a backup to [out]; [notes]: the moderation notes (ModNotesCopy). Returns what is in it. */
    fun write(out: OutputStream, now: Long, notes: ByteArray?, onPhone: Boolean): List<String> {
        val extras = buildMap {
            SafeFile(File(filesDir, "watch_time.json")).read { it }?.let { put(SettingsBackup.WATCH_TIME, it.toByteArray()) }
            notes?.let { put(SettingsBackup.MOD_NOTES, it) }
            SettingsBackup.PREFS.forEach { name ->
                readPrefs(name).takeIf { it.isNotEmpty() }?.let { put(SettingsBackup.prefsEntry(name), PrefsJson.encode(it)) }
            }
        }
        return SettingsBackup.export(stores, out, appVersion, now, extras, onPhone, account)
    }

    /** Keeps a copy on the phone. */
    fun keepCopy(reason: SafetyCopies.Reason, now: Long, notes: ByteArray?): SafetyCopies.Copy =
        copies.add(reason, now) { write(it, now, notes, onPhone = true) }

    /** Every copy, and the damaged files kept aside. */
    fun deleteCopies() {
        copies.clear()
        listOf(filesDir, stores, File(filesDir.parentFile, "databases")).forEach(DamagedFiles::deleteAll)
    }

    /** The staged backup becomes the restore the next start puts in place. */
    fun confirm() {
        confirmed.deleteRecursively()
        trial.delete()
        SafeFile.replace(staging, confirmed)
    }

    /** The staged restore isn't wanted after all, or it is confirmed but the restart didn't happen. */
    fun cancel() {
        staging.deleteRecursively()
        confirmed.deleteRecursively()
    }

    enum class Outcome {
        Nothing, Restored,
        /** What was there before the restore is back, as the app kept closing with it. */
        Undone,
        /** Nothing was changed: no copy of what is there could be made first (no space left, most likely). */
        NotRestored,
    }

    /**
     * Before any store is opened: puts a confirmed restore in place, after a copy of what it replaces. A restore the
     * app then crashes with, [CRASHES] times before it ran for a moment ([worked]), is undone from that copy: the
     * way to do so by hand is a screen that may never come up.
     */
    fun atStart(now: Long): Outcome {
        val tried = readTrial()
        if (tried != null && tried.crashes >= CRASHES) {
            val undo = File(filesDir, "restore_undo")
            val copy = copies.list().firstOrNull { it.number == tried.before }
            val staged = runCatching { copy?.file?.inputStream()?.use { SettingsBackup.stage(it, undo, onPhone = true) } }.getOrNull()
            confirmed.deleteRecursively()
            if (staged is SettingsBackup.StageResult.Ok) SettingsBackup.applyStaged(undo, filesDir, exact = true, writePrefs)
            trial.delete() // last: cut short, it is undone again at the next start
            return if (staged is SettingsBackup.StageResult.Ok) Outcome.Undone else Outcome.Nothing
        }
        if (!confirmed.isDirectory) return Outcome.Nothing
        // With a trial already: this restore was cut short halfway. Its copy from before is there; one made now would
        // hold half of it.
        if (tried == null) {
            try {
                val copy = keepCopy(SafetyCopies.Reason.Restore, now, notes = null) // notes are only added to
                SafeFile.writeWhole(trial, Trial(copy.number, 0).toString().toByteArray())
            } catch (_: Exception) {
                confirmed.deleteRecursively()
                return Outcome.NotRestored
            }
        }
        return if (SettingsBackup.applyStaged(confirmed, filesDir, exact = false, writePrefs) > 0) Outcome.Restored else Outcome.Nothing
    }

    /** Whether a restore has yet to prove itself. */
    val onTrial: Boolean get() = trial.exists()

    /** The app is crashing. */
    fun crashed() {
        runCatching { readTrial()?.let { trial.writeText(it.copy(crashes = it.crashes + 1).toString()) } }
    }

    private fun readTrial(): Trial? =
        runCatching { trial.readText().split(' ').map { it.toInt() } }.getOrNull()?.takeIf { it.size == 2 }?.let { (before, crashes) -> Trial(before, crashes) }

    /** The app has been on screen for a moment: a restore stays. */
    fun worked() {
        trial.delete()
    }

    companion object {
        private const val CRASHES = 2

        fun of(context: Context): PhoneBackup {
            fun prefs(name: String): SharedPreferences = context.getSharedPreferences(name, Context.MODE_PRIVATE)
            return PhoneBackup(
                context.filesDir,
                BuildConfig.VERSION_NAME,
                readPrefs = { prefs(it).all },
                writePrefs = { name, values ->
                    val edit = prefs(name).edit().clear()
                    values.forEach { (key, v) ->
                        when (v) {
                            is String -> edit.putString(key, v)
                            is Boolean -> edit.putBoolean(key, v)
                            is Int -> edit.putInt(key, v)
                            is Long -> edit.putLong(key, v)
                            is Float -> edit.putFloat(key, v)
                        }
                    }
                    edit.commit()
                },
            )
        }
    }
}
