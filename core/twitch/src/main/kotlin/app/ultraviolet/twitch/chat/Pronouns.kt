package app.ultraviolet.twitch.chat

import app.ultraviolet.twitch.TwitchJson
import app.ultraviolet.twitch.await
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException

/**
 * Chatters' pronouns from the community pronouns service (pronouns.alejo.io, the one Chatterino and 7TV users set
 * theirs in): the list of pronouns once, then one request per chatter. Not Twitch; fails gracefully.
 */
class PronounsApi(private val http: OkHttpClient, private val baseUrl: String = BASE_URL) {
    /** A pronoun as the service lists it: "He" / "Him"; [singular] ones ("Any", "Other") show only the subject. */
    data class Pronoun(val subject: String, val objectForm: String, val singular: Boolean)

    /** Pronoun ID -> pronoun (`GET /v1/pronouns`). Throws on network errors. */
    suspend fun all(): Map<String, Pronoun> = parseAll(get("pronouns") ?: throw IOException("Pronouns: no list"))

    /**
     * The pronoun IDs [login] set (main, optional second), or null when they set none (the service answers 404).
     * Throws on network errors.
     */
    suspend fun of(login: String): Pair<String, String?>? = get("users/" + login.lowercase())?.let(::parseUser)

    private suspend fun get(path: String): String? {
        val url = baseUrl.toHttpUrl().newBuilder().addPathSegments("v1/$path").build()
        return http.newCall(Request.Builder().url(url).build()).await().use {
            if (it.code == 404) return null
            if (!it.isSuccessful) throw IOException("Pronouns: HTTP ${it.code}")
            it.body.string()
        }
    }

    companion object {
        const val BASE_URL = "https://api.pronouns.alejo.io/"

        fun parseAll(body: String): Map<String, Pronoun> {
            val root = runCatching { TwitchJson.parseToJsonElement(body) as? JsonObject }.getOrNull() ?: return emptyMap()
            return root.mapNotNull { (id, v) ->
                val o = v as? JsonObject ?: return@mapNotNull null
                val subject = o.text("subject") ?: return@mapNotNull null
                id to Pronoun(subject, o.text("object").orEmpty(), o["singular"]?.jsonPrimitive?.booleanOrNull ?: false)
            }.toMap()
        }

        fun parseUser(body: String): Pair<String, String?>? {
            val o = runCatching { TwitchJson.parseToJsonElement(body) as? JsonObject }.getOrNull() ?: return null
            val main = o.text("pronoun_id")?.takeIf { it.isNotBlank() } ?: return null
            return main to o.text("alt_pronoun_id")?.takeIf { it.isNotBlank() }
        }

        /**
         * How a chatter's pronouns read: "He/Him"; with a second one the two subjects ("He/They"); a singular one
         * alone ("Any"). Null when the IDs aren't in [all].
         */
        fun display(ids: Pair<String, String?>, all: Map<String, Pronoun>): String? {
            val main = all[ids.first] ?: return null
            val alt = ids.second?.let { all[it] }
            return when {
                alt != null -> "${main.subject}/${alt.subject}"
                main.singular || main.objectForm.isBlank() -> main.subject
                else -> "${main.subject}/${main.objectForm}"
            }
        }

        private fun JsonObject.text(key: String): String? =
            this[key]?.takeUnless { it is JsonNull }?.let { runCatching { it.jsonPrimitive.contentOrNull }.getOrNull() }
    }
}
