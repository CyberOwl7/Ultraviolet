package app.ultraviolet.language

import org.junit.Assert.assertEquals
import org.junit.Test

class AppLanguageTest {
    private val tags = listOf("de", "en", "pt-BR", "zh-Hans", "zh-Hant")

    private fun check(vararg expected: Pair<String, String?>) =
        assertEquals(expected.toMap(), expected.associate { (tag, _) -> tag to AppLanguage.match(tag, tags) })

    @Test fun `a country in the tag doesn't matter`() =
        check("de" to "de", "de-AT" to "de", "pt-BR" to "pt-BR", "pt-PT" to "pt-BR", "nl" to null)

    @Test fun `Chinese goes by script, then by country`() = check(
        "zh-Hant" to "zh-Hant", "zh-Hant-TW" to "zh-Hant", "zh-Hans-HK" to "zh-Hans",
        "zh-TW" to "zh-Hant", "zh-HK" to "zh-Hant", "zh-MO" to "zh-Hant", "zh-CN" to "zh-Hans", "zh" to "zh-Hans",
    )
}
