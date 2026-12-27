package app.ultraviolet.translate

import app.ultraviolet.twitch.chat.ChatMessage
import app.ultraviolet.twitch.chat.Fragment
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.Locale

class LanguagesTest {
    private val list = LanguageList.parse(File("src/main/assets/translate/models.json").readText())

    @Test fun `every language of the app can be translated to`() {
        val locales = Regex("""android:name="([^"]+)"""").findAll(File("src/main/res/xml/locales_config.xml").readText()).map { it.groupValues[1] }.toList()
        assertTrue(locales.size > 10)
        assertEquals(emptyList<String>(), locales.filter { Languages.of(it) !in list.targets })
    }

    @Test fun `routes go through English`() {
        assertEquals(listOf("es-en"), list.route("es", "en"))
        assertEquals(listOf("en-de"), list.route("en", "de"))
        assertEquals(listOf("hbs-en", "en-zh_hant"), list.route("hbs", "zh_hant"))
        assertEquals(emptyList<String>(), list.route("es", "es"))
        assertEquals(emptyList<String>(), list.route("hbs", "hr"))
        assertNull(list.route("xx", "en"))
        // A phone in a language without files reads English.
        assertEquals(listOf("es-en"), list.route("es", "sw"))
    }

    @Test fun `tags become the files' names`() {
        assertEquals(listOf("pt", "zh_hant", "zh_hant", "zh", "nb", "id", "he"), listOf("pt-BR", "zh-Hant", "zh-TW", "zh-CN", "no", "id", "he").map(Languages::of))
        assertEquals("Spanish", Languages.nameOf("es", Locale.ENGLISH))
        assertEquals("Croatian, Bosnian, Serbian", Languages.nameOf("hbs", Locale.ENGLISH))
        assertTrue(list.sources.union(list.targets).map { Languages.nameOf(it, Locale.ENGLISH) }.none { it.length < 4 })
    }

    @Test fun `only the words are translated`() {
        assertEquals("hola a todos", Languages.wordsOf(message(Fragment.Mention("@pepe", "1", "pepe"), Fragment.Text(" holaaaaa a  "), Fragment.Emote("Kappa", "25", false), Fragment.Text(" todos https://x.tv/a"))))
        assertEquals("dile a @pepe que venga", Languages.wordsOf(message(Fragment.Text("dile a "), Fragment.Mention("@pepe", "1", "pepe"), Fragment.Text(" que venga"))))
        assertEquals("うますぎるwww", Languages.wordsOf(message(Fragment.Text("うますぎるwww"))))
        assertEquals("", Languages.wordsOf(message(Fragment.Emote("Kappa", "25", false), Fragment.Text(" 123 !!"))))
        assertEquals("", Languages.wordsOf(message(Fragment.Mention("@pepe", "1", "pepe"))))
    }

    private fun guess(text: String, target: String = "en", stream: String? = null, vararg scores: Pair<String, Double>) =
        Languages.guess(text, scores.toMap(), target, stream, list.sources)

    @Test fun `the stream's language settles what is close`() {
        val scores = arrayOf("pt" to 0.811, "es" to 0.807, "en" to 0.57)
        assertEquals("es", guess("hola a todos", stream = "es", scores = scores))
        assertEquals("pt", guess("hola a todos", stream = "pt", scores = scores))
        // But not what is clear.
        assertEquals("de", guess("guten abend", stream = "es", scores = arrayOf("de" to 0.9, "es" to 0.4)))
        // Nothing found: the stream's, unless that is what the user reads.
        assertEquals("de", guess("moin", stream = "de"))
        assertNull(guess("moin", stream = "en"))
        assertNull(guess("moin", stream = "other"))
    }

    @Test fun `someone who asks for a translation doesn't read the language`() {
        assertEquals("pl", guess("jaka to gra", scores = arrayOf("en" to 0.68, "pl" to 0.64)))
        assertEquals("en", guess("what game is this", scores = arrayOf("en" to 0.9, "nl" to 0.5)))
    }

    @Test fun `a script says it alone`() {
        assertEquals("ja", guess("草です"))
        assertEquals("ko", guess("안녕"))
        assertEquals("zh", guess("晚上好"))
        assertEquals("zh_hant", guess("這個遊戲很難"))
        assertEquals("ja", guess("草", stream = "ja"))
    }

    @Test fun `related languages share files, and Malay is mostly Indonesian`() {
        assertEquals("hbs", guess("dobra večer", scores = arrayOf("hr" to 0.8, "sl" to 0.7)))
        assertEquals("id", guess("selamat malam", scores = arrayOf("ms" to 0.8)))
        assertEquals("ms", guess("selamat malam", stream = "ms", scores = arrayOf("ms" to 0.8)))
    }
}

internal fun message(vararg fragments: Fragment, id: String = "m1") = ChatMessage(
    id = id, channelId = "100", userId = "1", login = "u", displayName = "U", color = "", badges = emptyList(), fragments = fragments.toList(),
    text = fragments.joinToString("") { it.text }, messageType = "text", bits = 0, reply = null, sourceChannelId = null, timestamp = "",
)
