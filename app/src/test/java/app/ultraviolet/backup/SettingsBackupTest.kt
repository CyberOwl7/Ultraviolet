package app.ultraviolet.backup

import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.preferencesOf
import androidx.datastore.preferences.core.stringPreferencesKey
import app.ultraviolet.storage.readPreferences
import app.ultraviolet.storage.writePreferences
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class SettingsBackupTest {
    @get:Rule val tmp = TemporaryFolder()

    private val value = stringPreferencesKey("value")

    private fun store(text: String) = writePreferences(preferencesOf(value to text))

    private fun store(dir: File, name: String, text: String) = File(dir, "$name.preferences_pb").apply { parentFile!!.mkdirs() }.writeBytes(store(text))

    private fun text(dir: File, name: String) = readPreferences(File(dir, "$name.preferences_pb").readBytes())!![value]

    /** A backup file with [entries]. */
    private fun zip(vararg entries: Pair<String, ByteArray>, manifest: String = "format=1\n"): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { z ->
            (listOf(SettingsBackup.MANIFEST to manifest.toByteArray()) + entries).forEach { (name, bytes) ->
                z.putNextEntry(ZipEntry(name)); z.write(bytes); z.closeEntry()
            }
        }
        return out.toByteArray()
    }

    private fun stage(bytes: ByteArray, current: File? = null, onPhone: Boolean = false, account: String? = null) =
        SettingsBackup.stage(ByteArrayInputStream(bytes), File(tmp.root, "r"), current, onPhone, account)

    @Test fun `secrets and caches stay out`() {
        assertTrue(SettingsBackup.included("playback.preferences_pb"))
        assertFalse(SettingsBackup.included("session.preferences_pb"))
        assertFalse(SettingsBackup.included("web_session.preferences_pb"))
        assertFalse(SettingsBackup.included("user_scripts.preferences_pb"))
        assertFalse(SettingsBackup.included("../evil.preferences_pb"))
        assertFalse(SettingsBackup.included("playback.preferences_pb.tmp"))
    }

    @Test fun `another account's records don't take the place of this one's`() {
        val src = tmp.newFolder("mine")
        store(src, "playback", "P1")
        store(src, "watch_streaks", "S1")
        val out = ByteArrayOutputStream()
        SettingsBackup.export(src, out, "1.0", account = "1")
        assertEquals(SettingsBackup.StageResult.Ok(listOf("playback"), otherAccount = true), stage(out.toByteArray(), account = "2"))
        val all = SettingsBackup.StageResult.Ok(listOf("playback", "watch_streaks"))
        assertEquals(all, stage(out.toByteArray(), account = "1"))
        assertEquals(all, stage(out.toByteArray(), account = null)) // nobody logged in: a new phone
    }

    @Test fun `export, stage and apply bring the stores back`() {
        val src = tmp.newFolder("src")
        store(src, "playback", "P1")
        store(src, "saved_channels", "S1")
        store(src, "session", "TOKEN")
        val out = ByteArrayOutputStream()
        assertEquals(listOf("playback", "saved_channels"), SettingsBackup.export(src, out, "1.0"))

        val files = tmp.newFolder("dest")
        val dest = File(files, "datastore")
        store(dest, "playback", "old")
        store(dest, "session", "mine")
        store(dest, "appearance", "kept")
        val staging = File(tmp.root, "restore")
        val staged = SettingsBackup.stage(ByteArrayInputStream(out.toByteArray()), staging, dest)
        assertEquals(SettingsBackup.StageResult.Ok(listOf("playback", "saved_channels")), staged)
        assertEquals(2, SettingsBackup.applyStaged(staging, files))

        assertEquals("P1", text(dest, "playback"))
        assertEquals("S1", text(dest, "saved_channels"))
        assertEquals("mine", text(dest, "session"))
        assertEquals("kept", text(dest, "appearance"))
        assertFalse(staging.exists())
    }

    @Test fun `parts the app couldn't read are left out`() {
        val now = tmp.newFolder("now")
        store(now, "playback", "mine")
        val result = stage(
            zip(
                "datastore/saved_channels.preferences_pb" to store("S1"),
                "datastore/appearance.preferences_pb" to ByteArray(40) { 0xFF.toByte() }, // damaged
                "datastore/playback.preferences_pb" to writePreferences(preferencesOf(intPreferencesKey("value") to 1)), // another kind of value: it would crash
                "files/watch_time.json" to "not json".toByteArray(),
                "files/mod_notes.json" to "[]".toByteArray(),
                "files/last-crash.txt" to "x".toByteArray(), // not part of a backup
            ),
            current = now,
        )
        assertEquals(SettingsBackup.StageResult.Ok(listOf("files/mod_notes.json", "saved_channels"), damaged = 3), result)
        assertEquals(listOf("mod_notes.json", "saved_channels.preferences_pb"), File(tmp.root, "r").walk().filter { it.isFile }.map { it.name }.sorted().toList())
    }

    @Test fun `damaged settings don't get into a backup`() {
        val src = tmp.newFolder("src")
        store(src, "playback", "P1")
        File(src, "appearance.preferences_pb").writeBytes(ByteArray(40) { 0xFF.toByte() })
        val extras = mapOf(SettingsBackup.WATCH_TIME to "{".toByteArray(), SettingsBackup.MOD_NOTES to "[]".toByteArray())
        assertEquals(listOf("playback", "files/mod_notes.json"), SettingsBackup.export(src, ByteArrayOutputStream(), "1.0", extras = extras))
    }

    @Test fun `who was live stays out, on the way in too`() {
        val live = stringPreferencesKey("known_live_ids")
        val settings = writePreferences(preferencesOf(value to "S", live to "1,2"))
        val src = tmp.newFolder("src")
        File(src, "settings.preferences_pb").writeBytes(settings)
        val out = ByteArrayOutputStream()
        SettingsBackup.export(src, out, "1.0")
        // A backup of this version, and one from before it was left out.
        listOf(out.toByteArray(), zip("datastore/settings.preferences_pb" to settings)).forEach { bytes ->
            assertEquals(SettingsBackup.StageResult.Ok(listOf("settings")), stage(bytes))
            assertEquals(preferencesOf(value to "S"), readPreferences(File(tmp.root, "r/datastore/settings.preferences_pb").readBytes()))
        }
    }

    @Test fun `a file doesn't send streams through someone else's server`() {
        val agreed = booleanPreferencesKey("token_proxy")
        val server = stringPreferencesKey("token_proxy_host")
        val bytes = zip("datastore/playback.preferences_pb" to writePreferences(preferencesOf(agreed to true, server to "proxy.example")))
        fun staged(onPhone: Boolean): Preferences {
            assertEquals(SettingsBackup.StageResult.Ok(listOf("playback")), stage(bytes, onPhone = onPhone))
            return readPreferences(File(tmp.root, "r/datastore/playback.preferences_pb").readBytes())!!
        }
        assertEquals(preferencesOf(server to "proxy.example"), staged(onPhone = false))
        assertEquals(true, staged(onPhone = true)[agreed]) // the phone's own copy: agreed to here
    }

    @Test fun `scripts come from the phone's own copies only, logins from none`() {
        val bytes = zip("datastore/user_scripts.preferences_pb" to store("x"), "datastore/session.preferences_pb" to store("x"))
        assertEquals(SettingsBackup.StageResult.Empty, stage(bytes))
        assertEquals(SettingsBackup.StageResult.Ok(listOf("user_scripts")), stage(bytes, onPhone = true))
    }

    @Test fun `a backup that breaks off halfway leaves nothing staged`() {
        val noise = ByteArray(200_000).also { java.util.Random(1).nextBytes(it) } // doesn't compress: the cut falls inside it
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { z ->
            z.putNextEntry(ZipEntry(SettingsBackup.MANIFEST)); z.write("format=1\n".toByteArray()); z.closeEntry()
            z.putNextEntry(ZipEntry("datastore/saved_channels.preferences_pb")); z.write(store("S1")); z.closeEntry()
            z.putNextEntry(ZipEntry("datastore/playback.preferences_pb")); z.write(noise); z.closeEntry()
        }
        val half = out.toByteArray().let { it.copyOf(it.size / 2) }
        val staging = File(tmp.root, "restore")
        val failure = runCatching { SettingsBackup.stage(ByteArrayInputStream(half), staging) }.exceptionOrNull()
        assertTrue(failure is java.io.IOException)
        // saved_channels was unpacked before the file broke off: it must not wait there for the next start.
        assertFalse(staging.exists())
    }

    @Test fun `a zip without the manifest is refused`() {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { z ->
            z.putNextEntry(ZipEntry("datastore/playback.preferences_pb")); z.write("x".toByteArray()); z.closeEntry()
        }
        val staging = File(tmp.root, "restore")
        assertEquals(SettingsBackup.StageResult.NotABackup, SettingsBackup.stage(ByteArrayInputStream(out.toByteArray()), staging))
        assertEquals(0, SettingsBackup.applyStaged(staging, tmp.newFolder("d")))
    }

    @Test fun `a file that holds far more than a backup is refused`() {
        fun zip(entries: Int, bytes: Int) = zip(*Array(entries) { i -> "datastore/store$i.preferences_pb" to ByteArray(bytes) })
        // Small as a file, big once unpacked.
        for (file in listOf(zip(entries = 6, bytes = 8 * 1024 * 1024), zip(entries = 300, bytes = 1))) {
            val staging = File(tmp.root, "restore")
            assertTrue(runCatching { SettingsBackup.stage(ByteArrayInputStream(file), staging) }.exceptionOrNull() is java.io.IOException)
            assertFalse(staging.exists())
        }
    }

    @Test fun `only the start of a manifest is read`() {
        val late = zip("datastore/playback.preferences_pb" to store("x"), manifest = " ".repeat(10_000) + "format=1\n")
        assertEquals(SettingsBackup.StageResult.NotABackup, stage(late))
    }

    @Test fun `entries outside the datastore folder are ignored`() {
        val bytes = zip("../../datastore/playback.preferences_pb" to store("x"), "datastore/../../playback.preferences_pb" to store("x"), "files/../../x" to store("x"))
        assertEquals(SettingsBackup.StageResult.Empty, stage(bytes))
    }
}
