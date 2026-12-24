package app.ultraviolet.backup

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.float
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.putJsonObject

/** SharedPreferences as JSON for a backup: each value with its kind, `{"on": {"b": true}}`. Text sets aren't used. */
internal object PrefsJson {
    fun encode(values: Map<String, Any?>): ByteArray = buildJsonObject {
        for ((key, value) in values.toSortedMap()) {
            val (kind, json) = when (value) {
                is String -> "s" to JsonPrimitive(value)
                is Boolean -> "b" to JsonPrimitive(value)
                is Int -> "i" to JsonPrimitive(value)
                is Long -> "l" to JsonPrimitive(value)
                is Float -> "f" to JsonPrimitive(value)
                else -> continue
            }
            putJsonObject(key) { put(kind, json) }
        }
    }.toString().toByteArray()

    /** Null when [bytes] isn't what [encode] writes. */
    fun decode(bytes: ByteArray): Map<String, Any>? = runCatching {
        Json.parseToJsonElement(bytes.decodeToString()).jsonObject.mapValues { (_, v) ->
            val (kind, value) = v.jsonObject.entries.single().let { it.key to it.value.jsonPrimitive }
            when (kind) {
                "s" -> value.content
                "b" -> value.boolean
                "i" -> value.int
                "l" -> value.long
                "f" -> value.float
                else -> error("Unknown kind")
            }
        }
    }.getOrNull()
}
