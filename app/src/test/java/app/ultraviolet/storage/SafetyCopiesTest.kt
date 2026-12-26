package app.ultraviolet.storage

import app.ultraviolet.backup.SettingsBackup
import app.ultraviolet.storage.SafetyCopies.Reason
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.IOException
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class SafetyCopiesTest {
    @get:Rule val tmp = TemporaryFolder()
    private val copies by lazy { SafetyCopies(tmp.root.resolve("copies")) }

    private fun zip(out: OutputStream, vararg entries: Pair<String, String>) {
        val z = ZipOutputStream(out)
        entries.forEach { (name, text) -> z.putNextEntry(ZipEntry(name)); z.write(text.toByteArray()); z.closeEntry() }
        z.finish()
    }

    private fun add(reason: Reason, now: Long, text: String) = copies.add(reason, now) { zip(it, "manifest.txt" to "$now", "a/b" to text) }

    private fun texts() = copies.list().map { it.reason to it.atMs / DAY }

    @Test fun `copies of each of the last days and weeks are kept`() {
        for (day in 0L..60L) add(Reason.Daily, day * DAY, "text $day")
        // The weeks (by the calendar of the epoch) start on days 56, 49, 42 …
        assertEquals(listOf(60L, 59L, 58L, 55L, 48L, 41L), copies.list().map { it.atMs / DAY })
    }

    @Test fun `copies before a logout or restore don't push out the daily ones`() {
        add(Reason.Daily, 1 * DAY, "one")
        for (i in 1L..9L) add(if (i % 2 == 0L) Reason.Logout else Reason.Restore, 2 * DAY + i, "x$i")
        assertEquals(listOf(Reason.Restore, Reason.Logout, Reason.Restore, Reason.Daily), copies.list().map { it.reason })
    }

    @Test fun `a day without a change makes no second copy`() {
        add(Reason.Daily, 1 * DAY, "same")
        add(Reason.Daily, 2 * DAY, "same")
        assertEquals(listOf(Reason.Daily to 2L), texts())
        assertFalse(copies.due(2 * DAY + 1000))
        add(Reason.Daily, 3 * DAY, "other")
        assertEquals(listOf(Reason.Daily to 3L, Reason.Daily to 2L), texts())
    }

    @Test fun `a wrong clock neither stops copies nor makes an old one the newest`() {
        assertTrue(copies.due(5 * DAY))
        add(Reason.Daily, 9000 * DAY, "ahead")
        assertTrue(copies.due(5 * DAY))
        add(Reason.Daily, 5 * DAY, "right")
        assertEquals(5L, copies.list().first().atMs / DAY)
        assertEquals("right", copies.newest("a/b") { it.decodeToString() })
    }

    @Test fun `a copy that can't be written leaves the others alone`() {
        add(Reason.Daily, 1 * DAY, "one")
        val failure = runCatching { copies.add(Reason.Daily, 2 * DAY) { it.write(1); throw IOException("No space left on device") } }
        assertTrue(failure.exceptionOrNull() is IOException)
        assertEquals(1, tmp.root.resolve("copies").listFiles()!!.size)
        assertEquals("one", copies.newest("a/b") { it.decodeToString() })
    }

    @Test fun `another account's copies are passed over`() {
        fun add(day: Long, account: String?, text: String) = copies.add(Reason.Daily, day * DAY) { out ->
            zip(out, SettingsBackup.MANIFEST to "format=1\n" + account?.let { "account=$it\n" }.orEmpty(), "a/b" to text)
        }
        add(1, null, "old")
        assertEquals("old", copies.newest("a/b", account = "1") { it.decodeToString() })
        add(2, "1", "mine")
        add(3, "2", "other")
        assertEquals("mine", copies.newest("a/b", account = "1") { it.decodeToString() })
        assertEquals("other", copies.newest("a/b") { it.decodeToString() })
    }

    @Test fun `the newest readable one is used`() {
        add(Reason.Daily, 1 * DAY, "good")
        add(Reason.Daily, 2 * DAY, "bad")
        add(Reason.Daily, 3 * DAY, "newest").file.writeBytes(ByteArray(100)) // damaged itself
        assertEquals("good", copies.newest("a/b") { b -> b.decodeToString().takeIf { it != "bad" } })
        assertNull(copies.newest("not/there") { it })
        copies.clear()
        assertEquals(emptyList<SafetyCopies.Copy>(), copies.list())
    }

    private companion object {
        const val DAY = 24 * 60 * 60_000L
    }
}
