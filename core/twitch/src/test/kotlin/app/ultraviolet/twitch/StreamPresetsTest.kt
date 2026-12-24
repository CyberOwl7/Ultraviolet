package app.ultraviolet.twitch

import app.ultraviolet.twitch.stream.StreamPreset
import app.ultraviolet.twitch.stream.StreamPresets
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StreamPresetsTest {
    private val presets = listOf(
        StreamPreset("Evening", "Chill evening stream | !discord", "509658", "Just Chatting", listOf("English", "Chill"), "en"),
        StreamPreset("Runs", "Any% attempts", "1", "Speedrunner \"Test\"", emptyList()),
    )

    @Test
    fun `round trip`() {
        val text = StreamPresets.encode(presets)
        assertTrue(text, text.contains("\"version\":1"))
        assertEquals(presets, StreamPresets.decode(text))
    }

    @Test
    fun `reads older or newer data without crashing`() {
        assertEquals(emptyList<StreamPreset>(), StreamPresets.decode(null))
        assertEquals(emptyList<StreamPreset>(), StreamPresets.decode("not json"))
        // Told apart, so that what can't be read isn't written over.
        assertEquals(emptyList<StreamPreset>(), StreamPresets.decodeOrNull(null))
        assertNull(StreamPresets.decodeOrNull("not json"))
        // Fields added by a later version are ignored, missing optional ones get defaults.
        val decoded = StreamPresets.decode("""{"version":2,"presets":[{"name":"A","title":"T","color":"#fff"}],"extra":true}""")
        assertEquals(listOf(StreamPreset("A", "T")), decoded)
    }

    @Test
    fun `cleans tags the way Twitch accepts them`() {
        assertEquals(
            listOf("English", "LetsPlay", "a1234567890123456789012345".take(25)),
            StreamPresets.cleanTags(listOf(" English ", "english", "Let's Play", "", "a1234567890123456789012345")),
        )
        assertEquals(10, StreamPresets.cleanTags((1..15).map { "t$it" }).size)
    }
}
