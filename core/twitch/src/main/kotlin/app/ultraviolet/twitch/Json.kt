package app.ultraviolet.twitch

import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

// Lenient readers: a key present as JSON null counts as missing. Other packages (e.g. live) have
// their own differently-behaving `str`/`obj`; import these explicitly where they are meant.

/** The string content of [key], or null when it is missing or null. Throws if it isn't a primitive. */
internal fun JsonObject.str(key: String): String? = this[key]?.takeUnless { it is JsonNull }?.jsonPrimitive?.contentOrNull

/** The object at [key], or null when it is missing or null. Throws if it isn't an object. */
internal fun JsonObject.obj(key: String): JsonObject? = this[key]?.takeUnless { it is JsonNull }?.jsonObject
