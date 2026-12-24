package app.ultraviolet.backup

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PrefsJsonTest {
    @Test fun `every kind of value comes back as it was`() {
        val values = mapOf<String, Any>("text" to "a \"b\" ü", "on" to true, "count" to 3, "position" to 5_000_000_000L, "zoom" to 1.25f)
        assertEquals(values, PrefsJson.decode(PrefsJson.encode(values)))
        // Another kind than the app wrote would crash it when it reads the value.
        assertEquals(Int::class, PrefsJson.decode(PrefsJson.encode(values))!!["count"]!!::class)
        assertEquals(Float::class, PrefsJson.decode(PrefsJson.encode(values))!!["zoom"]!!::class)
    }

    @Test fun `anything else isn't read`() {
        for (text in listOf("", "[]", "{\"a\":1}", "{\"a\":{\"i\":\"x\"}}", "{\"a\":{\"z\":1}}", "\u0000\u0000")) assertNull(text, PrefsJson.decode(text.toByteArray()))
    }
}
