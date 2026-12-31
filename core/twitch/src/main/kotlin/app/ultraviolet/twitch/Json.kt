package app.ultraviolet.twitch

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import java.time.Instant

// Lenient readers for JSON answers: a key that is missing, null or of another kind reads as null (as an empty list).
// The `live` package has a `str` of its own, which takes only strings.

/** The string content of the text, number or boolean at [key]. */
internal fun JsonObject.str(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull

/** The whole number at [key], also one sent as text ("81"). */
internal fun JsonObject.int(key: String): Int? = (this[key] as? JsonPrimitive)?.intOrNull

/** [int] for larger numbers; a fraction is cut off. */
internal fun JsonObject.long(key: String): Long? = (this[key] as? JsonPrimitive)?.let { it.longOrNull ?: it.doubleOrNull?.toLong() }

internal fun JsonObject.bool(key: String): Boolean? = (this[key] as? JsonPrimitive)?.booleanOrNull

/** The object at [key]. */
internal fun JsonObject.obj(key: String): JsonObject? = this[key] as? JsonObject

/** The list at [key]. */
internal fun JsonObject.arr(key: String): List<JsonElement> = (this[key] as? JsonArray).orEmpty()

/** The objects in the list at [key]. */
internal fun JsonObject.objects(key: String): List<JsonObject> = arr(key).filterIsInstance<JsonObject>()

/** A time as Twitch writes it (RFC 3339) in epoch milliseconds; null when missing or unreadable. */
internal fun epochMillis(rfc3339: String?): Long? = rfc3339?.let { runCatching { Instant.parse(it).toEpochMilli() }.getOrNull() }
