package app.ultraviolet.language

import app.ultraviolet.twitch.text.CoreCount
import app.ultraviolet.twitch.text.CoreText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/**
 * The texts of every language against the English ones. A text that isn't translated yet is fine (the app shows it in
 * English); a wrong placeholder would show the wrong thing or crash.
 */
class TranslationsTest {
    private val res = File("src/main/res")
    private val english = textsOf("values")
    private val folders = res.list().orEmpty()
        .filter { it.startsWith("values-") && File(res, it).list().orEmpty().any { f -> f.startsWith("strings") } }

    @Test fun `the language list names the languages there are`() {
        val listed = elements(File(res, "xml/locales_config.xml"), "locale").map { it.getAttribute("android:name") }.toSet()
        // values-pt-rBR is "pt-BR", values-b+zh+Hant "zh-Hant".
        val there = folders.map { it.removePrefix("values-").removePrefix("b+").replace("-r", "-").replace('+', '-') }
        assertEquals(there.toSet() + "en", listed)
    }

    @Test fun `translations have the English texts' names and placeholders`() {
        assertTrue("no texts in ${res.absolutePath}", english.size > 1_500)
        val wrong = folders.flatMap { folder ->
            textsOf(folder).mapNotNull { (name, forms) ->
                val original = english[name]
                when {
                    original == null -> "$folder: $name isn't an English text"
                    "other" !in forms -> "$folder: $name has no form for \"other\""
                    // A form for a single number may leave the number out ("one day"), never add one.
                    else -> forms.entries.firstOrNull { (form, text) ->
                        val expected = placeholders(original.getValue("other"))
                        if (form == "other") placeholders(text) != expected else !expected.containsAll(placeholders(text))
                    }?.let { "$folder: $name (${it.key}) has other placeholders than the English one: ${it.value}" }
                }
            }
        }
        assertEquals("", wrong.joinToString("\n"))
    }

    @Test fun `core's texts are the same in the app's resources`() {
        CoreText.entries.forEach { assertEquals(mapOf("other" to it.english), english["core_" + it.name.lowercase()]) }
        CoreCount.entries.forEach { assertEquals(mapOf("one" to it.one, "other" to it.other), english["core_" + it.name.lowercase()]) }
    }

    /** Text name to its forms: "other" alone for a string, the quantities of a plural. */
    private fun textsOf(folder: String): Map<String, Map<String, String>> =
        File(res, folder).listFiles().orEmpty().filter { it.name.startsWith("strings") }.flatMap { file ->
            elements(file, "string").map { it.getAttribute("name") to mapOf("other" to plain(it.textContent)) } +
                elements(file, "plurals").map { p ->
                    p.getAttribute("name") to p.getElementsByTagName("item").let { items ->
                        (0 until items.length).map { items.item(it) as Element }.associate { it.getAttribute("quantity") to plain(it.textContent) }
                    }
                }
        }.toMap()

    private fun elements(file: File, tag: String): List<Element> =
        DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file).getElementsByTagName(tag)
            .let { list -> (0 until list.length).map { list.item(it) as Element } }

    private fun plain(text: String) = text.replace("\\'", "'").replace("\\\"", "\"")

    /** How often each is used doesn't matter; "%%" is no placeholder but has to stay one sign. */
    private fun placeholders(text: String): Set<String> = Regex("""%(\d+\$)?([sd%]|\+?\.\df)|%""").findAll(text).map { it.value }.toSet()
}
