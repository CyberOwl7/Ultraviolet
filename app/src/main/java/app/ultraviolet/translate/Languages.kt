package app.ultraviolet.translate

import app.ultraviolet.twitch.chat.ChatMessage
import app.ultraviolet.twitch.chat.Fragment
import java.util.Locale

/**
 * The languages as the language files name them ("es", "zh_hant", "hbs" for Croatian, Bosnian and Serbian together), and
 * which one a chat message is in. No Android here, so it can be tested.
 */
object Languages {
    /** The language files' name for [tag], the app's or Twitch's name of a language ("pt-BR", "zh-Hant", "no"). */
    fun of(tag: String): String {
        val locale = Locale.forLanguageTag(tag)
        return when (val language = locale.language) {
            "zh" -> if (locale.script == "Hant" || locale.country in setOf("TW", "HK", "MO")) "zh_hant" else "zh"
            "no", "nn" -> "nb"
            "in" -> "id" // Java's old names
            "iw" -> "he"
            else -> language
        }
    }

    /** The name to translate from: Croatian, Bosnian and Serbian share their files. */
    fun source(language: String): String = if (language in SERBO_CROATIAN) "hbs" else language

    fun same(from: String, to: String): Boolean = source(from).removeSuffix("_hant") == source(to).removeSuffix("_hant")

    /** [language] in the words of [locale]: "Spanish". */
    fun nameOf(language: String, locale: Locale = Locale.getDefault()): String = when (language) {
        "hbs" -> SERBO_CROATIAN.joinToString(", ") { nameOf(it, locale) }
        "zh" -> Locale.forLanguageTag("zh-Hans").getDisplayName(locale)
        "zh_hant" -> Locale.forLanguageTag("zh-Hant").getDisplayName(locale)
        else -> Locale.forLanguageTag(language).getDisplayLanguage(locale)
    }.replaceFirstChar { it.titlecase(locale) }

    /**
     * What there is to translate in [m]: its words. Emotes, GIFs, cheers, links and the name it is addressed to stay out, as
     * they are seen in the message itself; so do letters held down ("holaaaa"), which make a word unknown. Empty: nothing.
     */
    fun wordsOf(m: ChatMessage): String {
        val text = buildString {
            for (f in m.fragments) when (f) {
                is Fragment.Text -> append(f.text)
                is Fragment.Mention -> append(f.text)
                else -> append(' ')
            }
        }.ifBlank { if (m.fragments.isEmpty()) m.text else "" }
        val words = text.replace(LINK, " ").replace(HELD, "$1").replace(SPACES, " ").trim().replace(ADDRESSED, "")
        return if (words.any(Char::isLetter)) words else ""
    }

    /**
     * The language of [text], for someone who wants to read it in [target]; null: can't be told. [scores] are the detector's
     * (language -> 0 to 1). It is unsure about a few words, so what Twitch chat is mostly written in counts more, and the
     * [stream]'s own language most. The user asked for a translation: [target] itself has to be clearly ahead.
     */
    fun guess(text: String, scores: Map<String, Double>, target: String, stream: String?, sources: Set<String>): String? {
        val spoken = stream?.let(::source)?.takeIf { it in sources }
        byScript(text, spoken)?.takeIf { it in sources }?.let { return it }
        val weighed = scores.entries
            // The detector has no Indonesian and takes it for Malay, which chat has far less of.
            .map { (code, score) -> source(if (code == "ms" && spoken != "ms") "id" else of(code)) to score }
            .filter { (language, _) -> language in sources }
            .groupBy({ it.first }, { it.second }).mapValues { (language, all) ->
                all.max() * when {
                    same(language, target) -> TARGET
                    language == spoken -> STREAM
                    language in COMMON -> 1.0
                    else -> RARE
                }
            }
        return weighed.maxByOrNull { it.value }?.key ?: spoken?.takeIf { !same(it, target) }
    }

    /** Languages told by their letters alone: a word or two is enough. */
    private fun byScript(text: String, stream: String?): String? {
        var kana = 0; var hangul = 0; var han = 0
        for (c in text.codePoints()) when (Character.UnicodeScript.of(c)) {
            Character.UnicodeScript.HIRAGANA, Character.UnicodeScript.KATAKANA -> kana++
            Character.UnicodeScript.HANGUL -> hangul++
            Character.UnicodeScript.HAN -> han++
            else -> Unit
        }
        return when {
            hangul > 0 && hangul >= kana -> "ko"
            kana > 0 -> "ja"
            han == 0 -> null
            stream == "ja" -> "ja"
            text.any { it in TRADITIONAL } -> "zh_hant"
            else -> "zh"
        }
    }

    private val LINK = Regex("""\b(?:https?://|www\.)\S+""", RegexOption.IGNORE_CASE)
    /** The same letter three times or more; not "www", which is laughter in Japanese. */
    private val HELD = Regex("""([a-vx-zA-VX-Z\u00C0-\u024F\u0400-\u04FF])\1{2,}""")
    private val SPACES = Regex("""\s+""")
    private val ADDRESSED = Regex("""^(?:@\w+[,:]?\s*)+""")

    private val SERBO_CROATIAN = listOf("hr", "bs", "sr")
    private const val TARGET = 0.8
    private const val STREAM = 1.35
    private const val RARE = 0.8
    private val COMMON = setOf("en", "es", "pt", "de", "fr", "ru", "ja", "ko", "zh", "zh_hant", "it", "pl", "tr", "uk", "th", "ar", "cs", "nl", "sv", "hu")

    /** Everyday characters that are written differently in simplified Chinese. */
    private const val TRADITIONAL = "這個們來時會說對開關為麼過還沒從學國東車馬門問間聽買賣貓嗎讓請謝誰點實話電遊戲難樂強鬥戰贏輸幾號歲氣兒媽愛處後麵體舊現發見長頭臺灣灣"
}
