package app.ultraviolet.storage

import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.preferencesOf
import androidx.datastore.preferences.core.stringPreferencesKey
import app.ultraviolet.backup.PhoneBackup
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class GuardedDataStoreTest {
    @get:Rule val tmp = TemporaryFolder()
    private val key = stringPreferencesKey("theme")
    private val file by lazy { File(tmp.root, "datastore/appearance.preferences_pb").apply { parentFile!!.mkdirs() } }
    private val broken = ByteArray(40) { 0xFF.toByte() }

    private fun store() = testDataStore(file, repairing(tmp.root, "appearance") { file })

    @Test fun `a damaged file doesn't stop the app, and is kept aside`() = runBlocking<Unit> {
        file.writeBytes(broken)
        val store = store()
        assertNull(store.data.first()[key])
        store.edit { it[key] = "dark" }
        assertEquals("dark", store.data.first()[key])
        assertArrayEquals(broken, File(tmp.root, "datastore/damaged/appearance.preferences_pb.1").readBytes())
    }

    @Test fun `a damaged file comes back from the phone's last copy`() = runBlocking<Unit> {
        file.writeBytes(writePreferences(preferencesOf(key to "light")))
        PhoneBackup(tmp.root, "1.0", { emptyMap() }, { _, _ -> }).keepCopy(SafetyCopies.Reason.Daily, 1, notes = null)
        file.writeBytes(broken)
        assertEquals("light", store().data.first()[key])
        assertEquals("light", readPreferences(file.readBytes())!![key]) // on the disk again too
    }
}
