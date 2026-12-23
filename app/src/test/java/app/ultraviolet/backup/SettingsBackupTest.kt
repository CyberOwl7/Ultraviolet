package app.ultraviolet.backup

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

    private fun store(dir: File, name: String, text: String) = File(dir, "$name.preferences_pb").writeText(text)

    @Test fun `secrets and caches stay out`() {
        assertTrue(SettingsBackup.included("playback.preferences_pb"))
        assertFalse(SettingsBackup.included("session.preferences_pb"))
        assertFalse(SettingsBackup.included("web_session.preferences_pb"))
        assertFalse(SettingsBackup.included("user_scripts.preferences_pb"))
        assertFalse(SettingsBackup.included("../evil.preferences_pb"))
        assertFalse(SettingsBackup.included("playback.preferences_pb.tmp"))
    }

    @Test fun `export, stage and apply bring the stores back`() {
        val src = tmp.newFolder("src")
        store(src, "playback", "P1")
        store(src, "saved_channels", "S1")
        store(src, "session", "TOKEN")
        val out = ByteArrayOutputStream()
        assertEquals(listOf("playback", "saved_channels"), SettingsBackup.export(src, out, "1.0"))

        val dest = tmp.newFolder("dest")
        store(dest, "playback", "old")
        store(dest, "session", "mine")
        store(dest, "appearance", "kept")
        val staging = File(tmp.root, "restore")
        val staged = SettingsBackup.stage(ByteArrayInputStream(out.toByteArray()), staging)
        assertEquals(SettingsBackup.StageResult.Ok(listOf("playback", "saved_channels")), staged)
        assertEquals(2, SettingsBackup.applyStaged(staging, dest))

        assertEquals("P1", File(dest, "playback.preferences_pb").readText())
        assertEquals("S1", File(dest, "saved_channels.preferences_pb").readText())
        assertEquals("mine", File(dest, "session.preferences_pb").readText())
        assertEquals("kept", File(dest, "appearance.preferences_pb").readText())
        assertFalse(staging.exists())
    }

    @Test fun `a backup that breaks off halfway leaves nothing staged`() {
        val noise = ByteArray(200_000).also { java.util.Random(1).nextBytes(it) } // doesn't compress: the cut falls inside it
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { z ->
            z.putNextEntry(ZipEntry(SettingsBackup.MANIFEST)); z.write("format=1\n".toByteArray()); z.closeEntry()
            z.putNextEntry(ZipEntry("datastore/saved_channels.preferences_pb")); z.write("S1".toByteArray()); z.closeEntry()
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
        fun zip(entries: Int, bytes: Int): ByteArray {
            val out = ByteArrayOutputStream()
            ZipOutputStream(out).use { z ->
                z.putNextEntry(ZipEntry(SettingsBackup.MANIFEST)); z.write("format=1\n".toByteArray()); z.closeEntry()
                repeat(entries) { i ->
                    z.putNextEntry(ZipEntry("datastore/store$i.preferences_pb")); z.write(ByteArray(bytes)); z.closeEntry()
                }
            }
            return out.toByteArray()
        }
        // Small as a file, big once unpacked.
        for (file in listOf(zip(entries = 6, bytes = 8 * 1024 * 1024), zip(entries = 300, bytes = 1))) {
            val staging = File(tmp.root, "restore")
            assertTrue(runCatching { SettingsBackup.stage(ByteArrayInputStream(file), staging) }.exceptionOrNull() is java.io.IOException)
            assertFalse(staging.exists())
        }
    }

    @Test fun `only the start of a manifest is read`() {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { z ->
            z.putNextEntry(ZipEntry(SettingsBackup.MANIFEST))
            z.write(ByteArray(10_000) { ' '.code.toByte() })
            z.write("format=1\n".toByteArray())
            z.closeEntry()
            z.putNextEntry(ZipEntry("datastore/playback.preferences_pb")); z.write("x".toByteArray()); z.closeEntry()
        }
        assertEquals(SettingsBackup.StageResult.NotABackup, SettingsBackup.stage(ByteArrayInputStream(out.toByteArray()), File(tmp.root, "r")))
    }

    @Test fun `entries outside the datastore folder are ignored`() {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { z ->
            z.putNextEntry(ZipEntry(SettingsBackup.MANIFEST)); z.write("format=1\n".toByteArray()); z.closeEntry()
            z.putNextEntry(ZipEntry("../../datastore/playback.preferences_pb")); z.write("x".toByteArray()); z.closeEntry()
            z.putNextEntry(ZipEntry("datastore/session.preferences_pb")); z.write("x".toByteArray()); z.closeEntry()
        }
        assertEquals(SettingsBackup.StageResult.Empty, SettingsBackup.stage(ByteArrayInputStream(out.toByteArray()), File(tmp.root, "r")))
    }
}
