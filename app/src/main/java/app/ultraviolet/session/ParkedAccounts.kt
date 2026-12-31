package app.ultraviolet.session

import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.mutablePreferencesOf
import androidx.datastore.preferences.core.stringPreferencesKey
import app.ultraviolet.storage.SafeFile
import app.ultraviolet.storage.readPreferences
import app.ultraviolet.storage.writePreferences
import app.ultraviolet.twitch.TwitchJson
import kotlinx.serialization.Serializable
import java.io.File
import java.io.IOException

/**
 * The accounts logged in on this phone besides the one in use, each parked in a folder of its own
 * (`files/accounts/<user ID>`): its logins as they are stored (encrypted, see TokenCipher) and what the phone noted about
 * its viewing and streaming ([STORES], [FILES]). Everything else (settings, saved channels, moderation notes) belongs to
 * the phone and stays where it is.
 *
 * Switching swaps those files. DataStores can't be swapped under the running app, so the app only notes whom to switch to
 * ([request]) and starts anew; [atStart] does the swap before any store is opened. It can be cut short anywhere: until
 * the notes say `ready` nothing the app uses has changed and it starts over, from then on only finished files are
 * moved into place, which can be repeated.
 *
 * Plain JVM file work (unit-tested). In no backup: it has logins in it.
 */
class ParkedAccounts(private val filesDir: File) {
    private val dir = File(filesDir, "accounts")
    private val note = File(dir, "switch.json")
    /** The account in use, being copied; becomes its folder once whole. */
    private val leaving = File(dir, "leaving")
    /** What takes the place of the files in use, finished. */
    private val ready = File(dir, "ready")

    /** [to]: the account wanted, null for none (to log in with another one). */
    @Serializable
    private data class Switch(
        val to: String?,
        val ready: Boolean = false,
        /** The folder of the account in use, if there is one, is a copy made for this switch, not older records of its own. */
        val copied: Boolean = false,
        /** Entries to put in place from [ParkedAccounts.ready], and ones the account wanted doesn't have. */
        val place: List<String> = emptyList(),
        val remove: List<String> = emptyList(),
    )

    enum class Outcome {
        Nothing, Switched,
        /** Nothing was changed (no space left, most likely). */
        Failed,
    }

    /** User IDs of the parked accounts. */
    fun ids(): List<String> = dir.listFiles().orEmpty().filter { it.isDirectory && ID.matches(it.name) }.map { it.name }.sorted()

    fun has(id: String): Boolean = ID.matches(id) && File(dir, id).isDirectory

    /** One of [id]'s stores as it is parked; null without one, or when it can't be read. */
    fun store(id: String, name: String): Preferences? =
        storeFile(id, name).takeIf { has(id) && it.isFile }?.let { readPreferences(it.readBytes()) }

    /** When that store was last written (epoch ms). */
    fun writtenAt(id: String, name: String): Long = storeFile(id, name).lastModified()

    fun edit(id: String, name: String, change: (MutablePreferences) -> Unit) {
        val prefs = store(id, name) ?: return
        val fresh = File(dir, "store.tmp")
        SafeFile.writeWhole(fresh, writePreferences(prefs.toMutablePreferences().also(change)))
        SafeFile.replace(fresh, storeFile(id, name))
    }

    private fun storeFile(id: String, name: String) = File(File(dir, id), storeEntry(name))

    fun delete(id: String) {
        if (has(id)) File(dir, id).deleteRecursively()
    }

    /** The next start switches to [to] (null: to no account, the login screen). */
    fun request(to: String?) {
        dir.mkdirs()
        writeNote(Switch(to))
    }

    /** The app couldn't be restarted after all. */
    fun cancel() {
        note.delete()
    }

    /**
     * Before any store is opened: makes the switch asked for. Also when none was: the account in use, logged in anew,
     * can be a parked one, whose records come back then.
     */
    fun atStart(): Outcome {
        val asked = readNote()
        if (asked?.ready == true) return finish(asked)
        val active = active(filesDir)
        val to = if (note.exists()) {
            if (asked == null) { // not readable: nothing has happened yet
                note.delete()
                return Outcome.Failed
            }
            asked.to
        } else {
            active?.takeIf(::has) ?: return Outcome.Nothing
        }
        val leavingFor = active?.takeIf { it != to }
        if (leavingFor != null && has(leavingFor)) {
            if (asked?.copied == true) {
                delete(leavingFor)
            } else {
                // Its records from before it logged in anew haven't come back yet (that failed): they do first, or the
                // copy made below would take their place.
                finish(tryToPrepare(leavingFor, leavingFor) ?: return Outcome.Failed)
            }
        }
        val switch = tryToPrepare(active, to)
        if (switch == null) {
            // The copy of the account in use may be made already: it must not count as a parked one.
            leavingFor?.let(::delete)
            return Outcome.Failed
        }
        return finish(switch)
    }

    /** [prepare]; null when it failed, with nothing left of it but maybe the copy of [active]. */
    private fun tryToPrepare(active: String?, to: String?): Switch? = try {
        prepare(active, to)
    } catch (_: Exception) {
        listOf(leaving, ready).forEach { it.deleteRecursively() }
        note.delete()
        null
    }

    private fun prepare(active: String?, to: String?): Switch {
        listOf(leaving, ready).forEach { it.deleteRecursively() }
        if (to != null && !has(to)) throw IOException("No such account")
        /** Logged in anew: the new logins stay, the records come back. */
        val again = active != null && active == to
        val from = to?.let { File(dir, it) }
        val place = mutableListOf<String>()
        val remove = mutableListOf<String>()

        for ((name, shared) in STORES) {
            val entry = storeEntry(name)
            val raw = live(entry).takeIf { it.isFile }?.readBytes()
            val now = raw?.let(::readPreferences)
            val (staying, own) = now?.asMap().orEmpty().entries.filterNot { name == SESSION && it.key.name == GUEST }.partition { it.key.name in shared }
            // One that can't be read goes along as it is: its account's app start repairs it (guardedDataStore).
            if (raw != null && (now == null || own.isNotEmpty())) write(leaving, entry, if (now == null) raw else prefsOf(own))
            if (again && name in LOGINS && own.isNotEmpty()) continue
            val parked = from?.let { File(it, entry) }?.takeIf { it.isFile }?.readBytes()
            if (again && parked == null) continue
            val theirs = parked?.let(::readPreferences)
            when {
                parked != null && theirs == null -> write(ready, entry, parked)
                staying.isEmpty() && theirs?.asMap().isNullOrEmpty() -> {
                    remove += entry
                    continue
                }
                else -> write(ready, entry, prefsOf(theirs?.asMap()?.entries.orEmpty() + staying))
            }
            place += entry
        }
        for (entry in FILES) {
            live(entry).takeIf { it.isFile }?.let { write(leaving, entry, it.readBytes()) }
            val parked = from?.let { File(it, entry) }?.takeIf { it.isFile }
            when {
                parked != null -> {
                    write(ready, entry, parked.readBytes())
                    place += entry
                }
                !again -> remove += entry
            }
        }
        if (active != null && !again) {
            check(ID.matches(active)) { "Not a user ID" }
            leaving.mkdirs()
            writeNote(Switch(to, copied = true))
            delete(active)
            SafeFile.replace(leaving, File(dir, active))
        } else {
            leaving.deleteRecursively()
        }
        return Switch(to, ready = true, place = place, remove = remove).also(::writeNote)
    }

    private fun finish(switch: Switch): Outcome {
        for (entry in switch.place) {
            // Not there any more: moved before the app was closed halfway.
            val fresh = File(ready, entry).takeIf { it.exists() } ?: continue
            val target = live(entry)
            target.parentFile?.mkdirs()
            SafeFile.replace(fresh, target)
        }
        switch.remove.forEach { live(it).delete() }
        // Last the note: cut short before that, all of this is simply done again.
        switch.to?.let(::delete)
        ready.deleteRecursively()
        note.delete()
        return Outcome.Switched
    }

    private fun live(entry: String): File = File(if (entry.startsWith(SHARED_PREFS)) filesDir.parentFile else filesDir, entry)

    private fun write(folder: File, entry: String, bytes: ByteArray) {
        val file = File(folder, entry)
        file.parentFile?.mkdirs()
        SafeFile.writeWhole(file, bytes)
    }

    private fun prefsOf(entries: Collection<Map.Entry<Preferences.Key<*>, Any>>): ByteArray {
        val prefs = mutablePreferencesOf()
        @Suppress("UNCHECKED_CAST")
        entries.forEach { (key, value) -> prefs[key as Preferences.Key<Any>] = value }
        return writePreferences(prefs)
    }

    private fun writeNote(switch: Switch) {
        val fresh = File(dir, "switch.tmp")
        SafeFile.writeWhole(fresh, TwitchJson.encodeToString(Switch.serializer(), switch).toByteArray())
        SafeFile.replace(fresh, note)
    }

    private fun readNote(): Switch? =
        if (note.isFile) runCatching { TwitchJson.decodeFromString(Switch.serializer(), note.readText()) }.getOrNull() else null

    companion object {
        private val ID = Regex("[0-9]{1,20}")
        private const val SHARED_PREFS = "shared_prefs/"

        const val SESSION = "session"
        const val WEB = "web_session"
        const val TV = "tv_session"
        private val LOGINS = setOf(SESSION, WEB, TV)

        /**
         * The DataStores that belong to an account, each with the names of the values in it that don't: settings, which
         * stay in place. New stores about an account's viewing or streaming go here and in AccountCleanup. (Stream
         * reminders stay with the phone: their jobs go on whoever is logged in.)
         */
        private val STORES: Map<String, Set<String>> = mapOf(
            SESSION to emptySet(),
            WEB to emptySet(),
            TV to emptySet(),
            "integrity_test" to setOf("enabled"),
            "watch_streaks" to setOf("offer_lurk", "notify_kept", "show_on_feed", "auto_save"),
            "live_seen" to setOf("globals_checked_at"),
            "catch_up" to emptySet(),
            "network" to emptySet(),
            "stream_presets" to emptySet(),
            "dismissed_banners" to emptySet(),
        )

        /** The same for files; SharedPreferences are read from theirs when first used, which is after [atStart]. */
        private val FILES = listOf("watch_time.json", "whispers.json", "drops_notes.json").flatMap { listOf(it, "$it.bak") } +
            listOf("stream_redeems.xml", "stream_redeems.xml.bak").map { SHARED_PREFS + it }

        private val lastUser = stringPreferencesKey(LAST_USER)
        /** In the session store: the user ID of the account whose data is on the phone (see SessionStore). */
        const val LAST_USER = "last_user_id"

        /** Also there: going on without an account, which ends with a switch. */
        const val GUEST = "guest"

        fun storeEntry(name: String) = "datastore/$name.preferences_pb"

        /** The account whose data is in use, also while its login has ended by itself; null: none. */
        fun active(filesDir: File): String? =
            File(filesDir, storeEntry(SESSION)).takeIf { it.isFile }?.let { readPreferences(it.readBytes()) }?.get(lastUser)

        /** Whether [entry] of a backup (backup/SettingsBackup) says something about an account. */
        fun belongsToAccount(entry: String): Boolean = entry.removePrefix("files/") in FILES || STORES.keys.any { storeEntry(it) == entry }
    }
}
