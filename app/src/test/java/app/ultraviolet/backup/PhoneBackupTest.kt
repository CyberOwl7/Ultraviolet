package app.ultraviolet.backup

import androidx.datastore.preferences.core.preferencesOf
import androidx.datastore.preferences.core.stringPreferencesKey
import app.ultraviolet.backup.PhoneBackup.Outcome
import app.ultraviolet.storage.SafetyCopies.Reason
import app.ultraviolet.storage.readPreferences
import app.ultraviolet.storage.writePreferences
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File

class PhoneBackupTest {
    @get:Rule val tmp = TemporaryFolder()

    /** A phone: its files folder and its SharedPreferences. */
    private class Phone(val dir: File) {
        val prefs = mutableMapOf<String, Map<String, Any>>()
        val backup = PhoneBackup(dir, "1.0", { prefs[it].orEmpty() }, { name, values -> prefs[name] = values })

        fun file(store: String) = File(dir, "datastore/$store.preferences_pb").apply { parentFile!!.mkdirs() }
        operator fun set(store: String, value: String) = file(store).writeBytes(writePreferences(preferencesOf(VALUE to value)))
        operator fun get(store: String): String? = file(store).takeIf { it.exists() }?.let { readPreferences(it.readBytes())!![VALUE] }

        fun saved(notes: ByteArray? = null) = ByteArrayOutputStream().also { backup.write(it, 1, notes, onPhone = false) }.toByteArray()

        fun restore(bytes: ByteArray) {
            val staged = SettingsBackup.stage(ByteArrayInputStream(bytes), backup.staging, backup.stores)
            assertTrue(staged is SettingsBackup.StageResult.Ok)
            backup.confirm()
        }
    }

    private lateinit var phone: Phone
    private lateinit var backup: ByteArray

    @Before fun setUp() {
        val old = Phone(tmp.newFolder("old"))
        old["saved_channels"] = "from the backup"
        old["playback"] = "from the backup"
        File(old.dir, "watch_time.json").writeText("""{"days":{"2026-01-01":{"t":60}}}""")
        old.prefs["video_positions"] = mapOf("v1" to 42L)
        old.prefs["continue_watching"] = mapOf("v1" to "x")
        backup = old.saved(notes = NOTES)
        phone = Phone(tmp.newFolder("phone"))
        phone["saved_channels"] = "mine"
        phone["appearance"] = "mine"
        phone["session"] = "my login"
        phone.prefs["video_positions"] = mapOf("v2" to 7L)
    }

    private fun assertMine() {
        assertEquals("mine", phone["saved_channels"])
        assertNull(phone["playback"])
        assertEquals("mine", phone["appearance"])
        assertEquals("my login", phone["session"])
        assertEquals(mapOf<String, Any>("v2" to 7L), phone.prefs["video_positions"])
        assertTrue(phone.prefs["continue_watching"].isNullOrEmpty())
        assertFalse(File(phone.dir, "watch_time.json").exists())
        assertFalse(SettingsBackup.notesFile(phone.dir).exists())
    }

    @Test fun `a restore goes in with all its parts, and what it replaces is kept`() {
        phone.restore(backup)
        assertEquals(Outcome.Restored, phone.backup.atStart(5))
        assertEquals("from the backup", phone["saved_channels"])
        assertEquals("from the backup", phone["playback"])
        assertEquals("mine", phone["appearance"])
        assertEquals("my login", phone["session"])
        assertEquals(mapOf<String, Any>("v1" to 42L), phone.prefs["video_positions"])
        assertTrue(File(phone.dir, "watch_time.json").readText().contains("2026-01-01"))
        assertEquals(NOTES.decodeToString(), SettingsBackup.notesFile(phone.dir).readText())
        // Fine from here on.
        assertTrue(phone.backup.onTrial)
        phone.backup.worked()
        assertEquals(Outcome.Nothing, phone.backup.atStart(6))

        // Back again, from the copy made before.
        val copy = phone.backup.copies.list().single()
        assertEquals(Reason.Restore, copy.reason)
        SettingsBackup.stage(copy.file.inputStream(), phone.backup.staging, onPhone = true)
        phone.backup.confirm()
        assertEquals(Outcome.Restored, phone.backup.atStart(7))
        assertEquals("mine", phone["saved_channels"])
        assertEquals(mapOf<String, Any>("v2" to 7L), phone.prefs["video_positions"])
    }

    @Test fun `a restore the app keeps crashing with is undone`() {
        phone.restore(backup)
        assertEquals(Outcome.Restored, phone.backup.atStart(5))
        phone.backup.crashed()
        assertEquals(Outcome.Nothing, phone.backup.atStart(6)) // once can be anything
        assertEquals("from the backup", phone["saved_channels"])
        phone.backup.crashed()
        assertEquals(Outcome.Undone, phone.backup.atStart(7))
        assertMine()
        assertFalse(phone.backup.onTrial)
        phone.backup.crashed() // nothing to count any more
        assertEquals(Outcome.Nothing, phone.backup.atStart(8))
    }

    @Test fun `an undo cut short is done again`() {
        phone.restore(backup)
        phone.backup.atStart(5)
        repeat(2) { phone.backup.crashed() }
        val failing = PhoneBackup(phone.dir, "1.0", { phone.prefs[it].orEmpty() }, { _, _ -> error("The process ends here") })
        assertTrue(runCatching { failing.atStart(6) }.isFailure)
        assertEquals(Outcome.Undone, phone.backup.atStart(7))
        assertMine()
    }

    @Test fun `a restore cut short goes on at the next start, with the copy made before it`() {
        phone.restore(backup)
        val failing = PhoneBackup(phone.dir, "1.0", { phone.prefs[it].orEmpty() }, { _, _ -> error("The process ends here") })
        assertTrue(runCatching { failing.atStart(5) }.isFailure)
        assertEquals("from the backup", phone["saved_channels"])
        assertEquals(Outcome.Restored, phone.backup.atStart(6))
        assertEquals(mapOf<String, Any>("v1" to 42L), phone.prefs["video_positions"])
        assertEquals(1, phone.backup.copies.list().size)
        repeat(2) { phone.backup.crashed() }
        assertEquals(Outcome.Undone, phone.backup.atStart(7))
        assertMine()
    }

    @Test fun `without room for a copy nothing is changed`() {
        File(phone.dir, "copies").writeText("in the way: no copy can be made")
        phone.restore(backup)
        assertEquals(Outcome.NotRestored, phone.backup.atStart(5))
        assertMine()
        assertEquals(Outcome.Nothing, phone.backup.atStart(6))
    }

    @Test fun `a restore that isn't confirmed does nothing`() {
        SettingsBackup.stage(ByteArrayInputStream(backup), phone.backup.staging, phone.backup.stores)
        assertEquals(Outcome.Nothing, phone.backup.atStart(5))
        phone.backup.confirm()
        phone.backup.cancel()
        assertEquals(Outcome.Nothing, phone.backup.atStart(6))
        assertMine()
        assertEquals(0, phone.backup.copies.list().size)
    }

    @Test fun `a logout by mistake can be undone`() {
        phone["watch_streaks"] = "a year of them"
        val copy = phone.backup.keepCopy(Reason.Logout, 5, notes = null)
        phone.file("watch_streaks").delete()
        SettingsBackup.stage(copy.file.inputStream(), phone.backup.staging, onPhone = true)
        phone.backup.confirm()
        phone.backup.atStart(6)
        assertEquals("a year of them", phone["watch_streaks"])
    }

    @Test fun `deleting the copies leaves nothing of them`() {
        phone.backup.keepCopy(Reason.Daily, 5, notes = null)
        File(phone.dir, "datastore/damaged").mkdirs()
        File(phone.dir, "datastore/damaged/session.preferences_pb.1").writeText("x")
        phone.backup.deleteCopies()
        assertEquals(0, phone.backup.copies.list().size)
        assertFalse(File(phone.dir, "datastore/damaged").exists())
        assertMine()
    }

    private companion object {
        val VALUE = stringPreferencesKey("value")
        val NOTES = """[{"channelId":"1","userId":"2","text":"friendly","createdAt":3}]""".toByteArray()
    }
}
