package app.ultraviolet.update

import app.ultraviolet.update.Changelog.Entry
import app.ultraviolet.update.Changelog.Piece
import app.ultraviolet.update.Changelog.Section
import app.ultraviolet.update.Changelog.Style
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.time.LocalDate

class ChangelogTest {
    @Test fun `versions, sections and entries over several lines`() {
        val md = """
            # Changelog

            - Not a version yet.

            ## [Unreleased]

            ## [1.2.0-beta.1] – 2026-12-25

            ### Fixed
            - One that goes
              on.
              - A part of it.
            - 

            ### Added
            - Two.

            ### Developer
            - Not shown.

            ## [1.1.0] – 2026-12-01

            ### Developer
            - Nothing for users.

            ## [1.0.0]
            ### Other
            Plain words.
        """.trimIndent()
        val expected = listOf(
            Changelog.Release(
                "1.2.0-beta.1", LocalDate.of(2026, 12, 25),
                listOf(
                    Section("Added", listOf(Entry("Two."))),
                    Section("Fixed", listOf(Entry("One that goes on."), Entry("A part of it.", nested = true))),
                ),
            ),
            Changelog.Release("1.0.0", null, listOf(Section("Other", listOf(Entry("Plain words."))))),
        )
        assertEquals(expected, Changelog.parse(md))
        assertEquals("Windows line ends", expected, Changelog.parse(md.replace("\n", "\r\n")))
    }

    @Test fun `fragments of several branches become one list`() {
        val md = "## [Unreleased]\n\n### Fixed\n- a\n\n### Added\n- b\n\n### Fixed\n- c\n"
        val release = Changelog.parse(md).single()
        assertEquals(null, release.version)
        assertEquals(listOf(Section("Added", listOf(Entry("b"))), Section("Fixed", listOf(Entry("a"), Entry("c")))), release.sections)
    }

    @Test fun `bold, italics and code`() {
        assertEquals(
            listOf(
                Piece("Groups:", Style.Bold), Piece(" tap ", Style.Plain), Piece("Show now", Style.Italic), Piece(" or ", Style.Plain),
                Piece("/monitor", Style.Code), Piece(", 2 * 3 * 4", Style.Plain),
            ),
            Changelog.pieces("**Groups:** tap *Show now* or `/monitor`, 2 * 3 * 4"),
        )
        assertEquals(listOf(Piece("/raid and /unraid", Style.Bold), Piece(" too", Style.Plain)), Changelog.pieces("**`/raid` and `/unraid`** too"))
    }

    @Test fun `the real changelog is read whole`() {
        val text = File("../CHANGELOG.md").readText()
        val releases = Changelog.parse(text)
        assertTrue("${releases.size} versions", releases.size >= 45)
        releases.filter { it.version != null }.forEach { r ->
            assertTrue("no date: ${r.version}", r.date != null)
            assertTrue("not a version: ${r.version}", UpdateCheck.versionCode(r.version!!) != null)
        }
        assertEquals("a version twice", releases.size, releases.map { it.version }.distinct().size)
        val marksLeft = releases.flatMap { it.sections }.flatMap { it.entries }
            .filter { e -> Changelog.pieces(e.text).any { it.style != Style.Code && ("**" in it.text || '`' in it.text) } }
        assertEquals("Markdown left in", emptyList<Entry>(), marksLeft)
    }
}
