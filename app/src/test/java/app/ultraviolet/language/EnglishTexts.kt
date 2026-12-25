package app.ultraviolet.language

import app.ultraviolet.R
import org.w3c.dom.Element
import java.io.File
import java.util.Locale
import javax.xml.parsers.DocumentBuilderFactory

/** The English texts for unit tests that look at what [AppTexts] says: `EnglishTexts.use { … }`. */
object EnglishTexts {
    private val texts: Map<String, Map<String, String>> by lazy {
        File("src/main/res/values").listFiles().orEmpty().filter { it.name.startsWith("strings") }.flatMap { file ->
            val root = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file).documentElement
            fun all(tag: String, of: Element = root) = of.getElementsByTagName(tag).let { list -> (0 until list.length).map { list.item(it) as Element } }
            fun plain(e: Element) = e.textContent.replace("\\'", "'").replace("\\\"", "\"")
            all("string").map { it.getAttribute("name") to mapOf("other" to plain(it)) } +
                all("plurals").map { p -> p.getAttribute("name") to all("item", p).associate { it.getAttribute("quantity") to plain(it) } }
        }.toMap()
    }

    private val names: Map<Int, String> by lazy {
        (R.string::class.java.fields + R.plurals::class.java.fields).associate { it.getInt(null) to it.name }
    }

    fun use(test: () -> Unit) {
        val before = AppTexts.withoutApp
        AppTexts.withoutApp = { id, quantity, args ->
            val forms = texts.getValue(names.getValue(id))
            String.format(Locale.ROOT, (if (quantity == 1) forms["one"] else null) ?: forms.getValue("other"), *args)
        }
        try {
            test()
        } finally {
            AppTexts.withoutApp = before
        }
    }
}
