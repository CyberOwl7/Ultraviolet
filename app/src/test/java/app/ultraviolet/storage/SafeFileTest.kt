package app.ultraviolet.storage

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException

class SafeFileTest {
    @get:Rule val tmp = TemporaryFolder()

    private val path get() = File(tmp.root, "log.json")
    private val file get() = SafeFile(path)
    private val damaged get() = File(tmp.root, "damaged").listFiles().orEmpty().associate { it.name to it.readText() }

    /** What isn't "ok…" can't be read. */
    private fun parse(text: String): String {
        require(text.startsWith("ok")) { "damaged" }
        return text
    }

    @Test fun `what was written is read`() {
        assertNull(file.read(parse = ::parse))
        file.write("ok 1")
        file.write("ok 2")
        assertEquals("ok 2", file.read(parse = ::parse))
        assertFalse(File(tmp.root, "log.json.tmp").exists())
    }

    @Test fun `a damaged file is put aside and the version before is read, and stays`() {
        file.write("ok 1")
        file.write("ok 2")
        path.writeText("\u0000\u0000\u0000")
        assertEquals("ok 1", file.read(parse = ::parse))
        assertEquals(mapOf("log.json.1" to "\u0000\u0000\u0000"), damaged)
        file.write("ok 3")
        assertEquals("ok 3", file.read(parse = ::parse))
        path.writeText("")
        assertEquals("ok 1", file.read(parse = ::parse))
    }

    @Test fun `with both versions damaged the caller is asked`() {
        path.writeText("x")
        File(tmp.root, "log.json.bak").writeText("y")
        assertEquals("ok copy", file.read(lost = { "ok copy" }, parse = ::parse))
        assertEquals(setOf("x", "y"), damaged.values.toSet())
        // Nothing there (cleared, or never written) isn't damage.
        assertNull(file.read(lost = { "ok copy" }, parse = ::parse))
    }

    @Test fun `closed halfway through a write, the last whole version is read`() {
        file.write("ok 1")
        File(tmp.root, "log.json.tmp").writeText("ok ha")
        assertEquals("ok 1", file.read(parse = ::parse))
        // Between its two steps: the old one is the version before already, the new one not in its place yet.
        SafeFile.replace(path, File(tmp.root, "log.json.bak"))
        assertEquals("ok 1", file.read(parse = ::parse))
    }

    @Test fun `what can't be read now isn't taken for nothing`() {
        path.mkdirs() // reading it fails
        File(path, "x").writeText("x")
        assertTrue(runCatching { file.read(parse = ::parse) }.exceptionOrNull() is IOException)
        assertTrue(path.exists())
        assertNull(file.readOrSetAside(::parse))
        assertFalse(path.exists())
        file.write("ok")
        assertEquals("ok", file.read(parse = ::parse))
    }

    @Test fun `nothing of an account stays after its logout`() {
        file.write("ok 1")
        path.writeText("secret")
        file.read(parse = ::parse)
        file.write("ok 2")
        file.write("ok 3")
        file.write("ok nobody", keepPrevious = false)
        assertEquals(listOf("log.json"), tmp.root.walk().filter { it.isFile }.map { it.name }.toList())
        file.delete()
        assertEquals(0, tmp.root.walk().filter { it.isFile }.count())
    }

    @Test fun `only the newest damaged files are kept`() {
        for (i in 1..12) {
            path.writeText("bad $i")
            DamagedFiles.moveAside(path)
        }
        assertEquals(mapOf("log.json.11" to "bad 11", "log.json.12" to "bad 12"), damaged)
    }
}
