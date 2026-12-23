package app.ultraviolet.twitch

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

// Lenient readers for JSON answers: a key that is missing, null or of another kind reads as null (as an empty list).
// The `live` package has a `str` of its own, which takes only strings.

/** The string content of the text, number or boolean at [key]. */
internal fun JsonObject.str(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull

/** The object at [key]. */
internal fun JsonObject.obj(key: String): JsonObject? = this[key] as? JsonObject

/** The objects in the list at [key]. */
internal fun JsonObject.objects(key: String): List<JsonObject> = (this[key] as? JsonArray).orEmpty().filterIsInstance<JsonObject>()
