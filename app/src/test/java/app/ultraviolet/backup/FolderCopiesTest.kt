package app.ultraviolet.backup

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class FolderCopiesTest {
    private class Fake : BackupFolder {
        val files = linkedMapOf<String, ByteArray>()
        var room = Int.MAX_VALUE
        var cutsShort = false
        var readable = true
        var crash = false

        override fun list() = files.keys.map { BackupFolder.Doc("id:$it", it) }
        override fun create(name: String): String {
            files[name] = ByteArray(0)
            return "id:$name"
        }
        override fun write(id: String, bytes: ByteArray) {
            if (crash) throw OutOfMemoryError() // like the process ending: nothing cleans up
            if (bytes.size > room) throw IOException("No space left on device")
            files[id.removePrefix("id:")] = if (cutsShort) bytes.copyOf(bytes.size / 2) else bytes
        }
        override fun read(id: String) = files[id.removePrefix("id:")].takeIf { readable }
        override fun delete(id: String) {
            files.remove(id.removePrefix("id:")) ?: throw IOException("Not there")
        }
    }

    private val folder = Fake()
    private var state = FolderState(folder = "content://x", tag = "mine")

    private fun backup(text: String, now: Long) = ByteArrayOutputStream().also { out ->
        ZipOutputStream(out).use { z ->
            listOf("manifest.txt" to "$now", "datastore/a" to text).forEach { (n, t) -> z.putNextEntry(ZipEntry(n)); z.write(t.toByteArray()); z.closeEntry() }
        }
    }.toByteArray()

    private fun save(day: Long, text: String = "text $day") {
        state = FolderCopies.save(folder, state, backup(text, day * DAY), day * DAY) { state = it }
    }

    private fun days(tag: String = "mine") = folder.list().mapNotNull { FolderCopies.parse(it) }.filter { it.tag == tag }
        .sortedByDescending { it.number }.map { Math.round(it.atMs.toDouble() / DAY) }

    @Test fun `the last days and weeks are kept`() {
        for (day in 1L..60L) save(day)
        assertEquals(listOf(60L, 59L, 58L), days().take(3))
        assertEquals(6, days().size)
        assertTrue(days().last() in 38L..42L)
    }

    @Test fun `files of another install and the user's own are never deleted`() {
        val others = (1..40).map { FolderCopies.name(it * DAY, "old", it) } + "ultraviolet-backup-2026-12-24.zip" + "photo.jpg"
        others.forEach { folder.files[it] = byteArrayOf(1) }
        for (day in 41L..80L) save(day)
        assertTrue(folder.files.keys.containsAll(others))
        assertEquals(6, days().size)
    }

    @Test fun `nothing new makes no second file, unless the first is gone`() {
        save(1, "same")
        save(2, "same")
        assertEquals(listOf(1L), days())
        assertEquals(2 * DAY, state.savedAt)
        folder.files.clear()
        save(3, "same")
        assertEquals(listOf(3L), days())
    }

    @Test fun `a failed backup leaves the ones before and no broken file`() {
        for (day in 1L..3L) save(day)
        val before = folder.files.keys.toList()
        folder.room = 0
        assertTrue(runCatching { save(4) }.exceptionOrNull() is IOException)
        folder.room = Int.MAX_VALUE
        folder.cutsShort = true
        assertTrue(runCatching { save(4) }.exceptionOrNull() is IOException)
        assertEquals(before, folder.files.keys.toList())
        folder.cutsShort = false
        save(4)
        assertEquals(4L, days().first())
        assertNull(state.unfinished)
    }

    @Test fun `what is left of a backup cut short by the app closing goes`() {
        save(1)
        folder.crash = true
        runCatching { save(2) }
        assertEquals(2, folder.files.size)
        assertNotNull(state.unfinished)
        folder.crash = false
        save(3)
        assertEquals(listOf(3L, 1L), days())
    }

    @Test fun `a file that can't be read back pushes none out`() {
        for (day in 1L..3L) save(day)
        folder.readable = false
        for (day in 4L..20L) save(day)
        assertEquals(20, days().size)
    }

    @Test fun `names are read back, also with a number added`() {
        val name = FolderCopies.name(5 * DAY, "abc234", 12)
        assertEquals(FolderCopies.Entry("x", 5 * DAY, "abc234", 12), FolderCopies.parse(BackupFolder.Doc("x", name)))
        assertNotNull(FolderCopies.parse(BackupFolder.Doc("x", name.replace(".zip", " (1).zip"))))
        assertNull(FolderCopies.parse(BackupFolder.Doc("x", "ultraviolet-backup-2026-12-24.zip")))
    }

    @Test fun `due once a day, and again soon after a failure`() {
        assertFalse(FolderState().due(5 * DAY))
        save(5)
        assertFalse(state.due(5 * DAY + DAY / 2))
        assertTrue(state.due(6 * DAY))
        assertTrue(state.due(2 * DAY)) // the clock was ahead
        val failed = state.failed(FolderState.Problem.NoFolder, 6 * DAY).failed(FolderState.Problem.NotSaved, 7 * DAY)
        assertTrue(failed.due(7 * DAY + 1))
        assertEquals(6 * DAY, failed.failingSince)
    }

    private companion object {
        const val DAY = 24 * 60 * 60_000L
    }
}
