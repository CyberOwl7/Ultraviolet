package app.ultraviolet.twitch.stream

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * A saved set of stream info (title, category, tags, language) the user can apply with one tap, e.g. "Just
 * Chatting evening" or "Speedrun". Stored on the phone as JSON (see [StreamPresets]); the category is kept by ID
 * and name so applying needs no lookup.
 */
@Serializable
data class StreamPreset(
    val name: String,
    val title: String,
    val gameId: String = "",
    val gameName: String = "",
    val tags: List<String> = emptyList(),
    val language: String = "",
)

/**
 * (De)serialization of the preset list. Versioned so a later format change can migrate instead of losing presets;
 * unreadable data gives an empty list rather than a crash.
 */
object StreamPresets {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    @Serializable
    private data class Stored(val version: Int = 1, val presets: List<StreamPreset> = emptyList())

    fun encode(presets: List<StreamPreset>): String = json.encodeToString(Stored.serializer(), Stored(presets = presets))

    fun decode(text: String?): List<StreamPreset> = decodeOrNull(text).orEmpty()

    /** Null when there is something in [text], but it can't be read. */
    fun decodeOrNull(text: String?): List<StreamPreset>? {
        if (text.isNullOrBlank()) return emptyList()
        return runCatching { json.decodeFromString(Stored.serializer(), text).presets }.getOrNull()
    }

    /** Twitch's tag rules: up to 10 tags, each 1–25 letters/digits (no spaces or symbols). Returns the cleaned list. */
    fun cleanTags(raw: List<String>): List<String> =
        raw.map { tag -> tag.trim().filter { it.isLetterOrDigit() }.take(25) }
            .filter { it.isNotEmpty() }
            .distinctBy { it.lowercase() }
            .take(10)
}
