package app.ultraviolet.update

import java.time.LocalDate

/**
 * CHANGELOG.md as Settings › Changelog shows it. The build puts the file in the app (`packageChangelog` in
 * app/build.gradle.kts), so it can be read offline and needs nothing from GitHub. Plain JVM (unit-tested).
 */
object Changelog {
    const val ASSET = "changelog.md"

    /** One version's changes; [version] null: made after the last release (a build between releases has them). */
    data class Release(val version: String?, val date: LocalDate?, val sections: List<Section>)

    /** "Added", "Fixed", … and its entries. */
    data class Section(val name: String, val entries: List<Entry>)

    /** One change, still with its Markdown for bold, italics and code; [nested] under the entry before it. */
    data class Entry(val text: String, val nested: Boolean = false)

    /** The order scripts/changelog.js writes them in; others follow. */
    private val ORDER = listOf("Added", "Changed", "Deprecated", "Removed", "Fixed", "Security")

    /** For those who build the app, not those who use it. */
    private const val DEVELOPER = "Developer"

    private val VERSION = Regex("""^## \[([^\]]+)](?:\s+\S+\s+(\d{4}-\d{2}-\d{2}))?""")
    private val SECTION = Regex("""^### +(.+?)\s*$""")
    private val BULLET = Regex("""^(\s*)[-*] +(.*)$""")

    /** Every version with something in it for users, in the file's order (newest first). */
    fun parse(markdown: String): List<Release> {
        val releases = mutableListOf<Release>()
        var version: String? = null
        var date: LocalDate? = null
        var sections: LinkedHashMap<String, MutableList<Entry>>? = null // null before the first version
        var entries: MutableList<Entry>? = null
        var open = false // the last entry can go on in the next line

        fun finish() {
            val found = sections.orEmpty().filter { (name, list) -> name != DEVELOPER && list.isNotEmpty() }
                .map { (name, list) -> Section(name, list) }
                .sortedBy { s -> ORDER.indexOf(s.name).let { if (it < 0) ORDER.size else it } }
            if (found.isNotEmpty()) releases += Release(version, date, found)
        }

        for (line in markdown.lineSequence()) {
            val head = VERSION.find(line)
            if (head != null) {
                finish()
                version = head.groupValues[1].takeIf { it != "Unreleased" }
                date = head.groupValues[2].takeIf { it.isNotEmpty() }?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
                sections = LinkedHashMap()
                entries = null
                open = false
                continue
            }
            val found = sections ?: continue
            val section = SECTION.find(line)
            val bullet = BULLET.find(line)
            when {
                section != null -> {
                    // Several fragments may each have an "Added": one list.
                    entries = found.getOrPut(section.groupValues[1]) { mutableListOf() }
                    open = false
                }
                line.isBlank() -> open = false
                bullet != null -> {
                    val text = bullet.groupValues[2].trim()
                    open = text.isNotEmpty()
                    if (open) entries?.add(Entry(text, nested = bullet.groupValues[1].isNotEmpty()))
                }
                open -> entries?.let { it[it.lastIndex] = it.last().copy(text = it.last().text + " " + line.trim()) }
                else -> {
                    entries?.add(Entry(line.trim()))
                    open = true
                }
            }
        }
        finish()
        return releases
    }

    enum class Style { Plain, Bold, Italic, Code }

    data class Piece(val text: String, val style: Style)

    private val MARKS = Regex("""\*\*(.+?)\*\*|\*(\S(?:[^*]*\S)?)\*|`([^`]+)`""")

    /** An entry's text cut at its `**bold**`, `*italic*` and `` `code` ``, the marks taken out. */
    fun pieces(text: String): List<Piece> = buildList {
        var at = 0
        for (m in MARKS.findAll(text)) {
            if (m.range.first > at) add(Piece(text.substring(at, m.range.first), Style.Plain))
            val (bold, italic, code) = m.destructured
            add(
                when {
                    bold.isNotEmpty() -> Piece(bold.replace("`", ""), Style.Bold) // "**`/raid`**" is just bold
                    italic.isNotEmpty() -> Piece(italic, Style.Italic)
                    else -> Piece(code, Style.Code)
                },
            )
            at = m.range.last + 1
        }
        if (at < text.length) add(Piece(text.substring(at), Style.Plain))
    }
}
