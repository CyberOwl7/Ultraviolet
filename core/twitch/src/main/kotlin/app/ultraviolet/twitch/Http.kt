package app.ultraviolet.twitch

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.ResponseBody
import java.io.IOException
import java.util.UUID
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** The one JSON configuration for everything Twitch sends: unknown fields are ignored, missing ones use defaults. */
val TwitchJson: Json = Json {
    ignoreUnknownKeys = true
    explicitNulls = false
    coerceInputValues = true
}

/** Runs an OkHttp call without blocking a thread; cancelling the coroutine cancels the call. */
suspend fun Call.await(): Response = suspendCancellableCoroutine { cont ->
    cont.invokeOnCancellation { runCatching { cancel() } }
    enqueue(object : Callback {
        override fun onResponse(call: Call, response: Response) {
            cont.resume(response) { _, _, _ -> response.close() }
        }

        override fun onFailure(call: Call, e: IOException) {
            if (!cont.isCancelled) cont.resumeWithException(e)
        }
    })
}

/**
 * As [await], with [read] run on OkHttp's own thread before the caller goes on. For answers with a body: read after
 * [await], it would arrive on the caller's thread, which for most of the app's requests is the main one.
 */
suspend fun <T> Call.await(read: (Response) -> T): T = suspendCancellableCoroutine { cont ->
    cont.invokeOnCancellation { runCatching { cancel() } }
    enqueue(object : Callback {
        // (Resuming does nothing once the coroutine was cancelled.)
        override fun onResponse(call: Call, response: Response) = cont.resumeWith(runCatching { response.use(read) })

        override fun onFailure(call: Call, e: IOException) = cont.resumeWithException(e)
    })
}

/** The longest answer read as text: the biggest there are (a channel's emotes) take a few MB. */
const val MAX_TEXT_BYTES = 32L * 1024 * 1024

/**
 * `string()` for anything a server sends, at most [max] bytes of it: more throws an IOException. Without an end to it,
 * one bad answer (also a small one that unpacks to gigabytes) would take all the memory there is and the app with it.
 */
fun ResponseBody.text(max: Long = MAX_TEXT_BYTES): String {
    if (source().request(max + 1)) {
        close()
        throw IOException("Answer too long")
    }
    return string()
}

/** Runs [read] (parsing a server's answer: up to megabytes of JSON) away from the caller's thread, mostly the main one. */
@PublishedApi
internal suspend fun <T> parsing(read: () -> T): T = withContext(Dispatchers.Default) { read() }

/** Sends [request] and returns the answer's status code and text. */
internal suspend fun OkHttpClient.answer(request: Request): Pair<Int, String> =
    newCall(request).await { it.code to it.body.text() }

/** The text at [url], or null when there is none (404); another error status throws, naming the [service]. */
internal suspend fun OkHttpClient.getText(url: HttpUrl, service: String): String? {
    val (code, text) = answer(Request.Builder().url(url).build())
    if (code == 404) return null
    if (code !in 200..299) throw IOException("$service: HTTP $code")
    return text
}

/** A Twitch API call that returned an error status. [status] is the HTTP status code. */
class TwitchApiException(val status: Int, message: String) : IOException("Twitch API error $status: $message")

/** The body of a GQL request with its [query] written out; [operation] names it when given. */
internal fun gqlQuery(query: String, operation: String? = null, variables: JsonObjectBuilder.() -> Unit): JsonObject = buildJsonObject {
    if (operation != null) put("operationName", operation)
    put("query", query)
    putJsonObject("variables", variables)
}

/** The body of a GQL request for one of the website's stored queries, known by its [hash]. */
internal fun gqlPersisted(operation: String, hash: String, variables: JsonObjectBuilder.() -> Unit): JsonObject = buildJsonObject {
    put("operationName", operation)
    putJsonObject("variables", variables)
    putPersistedQuery(hash)
}

/** Names the stored query to run by its [hash]. */
internal fun JsonObjectBuilder.putPersistedQuery(hash: String) {
    putJsonObject("extensions") {
        putJsonObject("persistedQuery") {
            put("version", 1)
            put("sha256Hash", hash)
        }
    }
}

/** 32 random hex digits, as the website makes its device and transaction IDs. */
internal fun randomHexId(): String = UUID.randomUUID().toString().replace("-", "")

/**
 * A POST of [body] to Twitch's GQL endpoint [url] the way the web player sends it: as [clientId], signed in with
 * [auth] (an OAuth token) when given, plus [headers].
 */
internal fun gqlRequest(
    url: String,
    clientId: String,
    body: JsonObject,
    auth: String? = null,
    headers: Map<String, String> = emptyMap(),
): Request = Request.Builder().url(url)
    .header("Client-ID", clientId)
    .apply { headers.forEach { (k, v) -> header(k, v) } }
    .apply { if (auth != null) header("Authorization", "OAuth $auth") }
    .post(body.toString().toRequestBody(GQL_BODY_TYPE))
    .build()

/**
 * Sends [gqlRequest] and returns the answer's text. An answer outside 2xx throws [TwitchApiException] with the
 * message [error] makes of its status and text.
 */
internal suspend fun OkHttpClient.postGql(
    url: String,
    clientId: String,
    body: JsonObject,
    auth: String? = null,
    headers: Map<String, String> = emptyMap(),
    error: (status: Int, text: String) -> String = { status, _ -> "Twitch answered $status" },
): String {
    val (code, text) = answer(gqlRequest(url, clientId, body, auth, headers))
    if (code !in 200..299) throw TwitchApiException(code, error(code, text))
    return text
}

/** [postGql] for what can be read without a login too: asked again without [auth] when Twitch no longer takes that. */
internal suspend fun OkHttpClient.postGqlLoginOptional(url: String, clientId: String, body: JsonObject, auth: String?): String = try {
    postGql(url, clientId, body, auth)
} catch (e: TwitchApiException) {
    if (auth == null || e.status != 401) throw e
    postGql(url, clientId, body)
}

/** The `data` object of a GQL answer [text]; throws [TwitchApiException] (200) when the answer has none. */
internal fun gqlData(text: String): JsonObject {
    val root = TwitchJson.parseToJsonElement(text) as? JsonObject ?: throw TwitchApiException(200, "Unexpected answer")
    return root.obj("data") ?: throw TwitchApiException(200, "No data from Twitch")
}

private val GQL_BODY_TYPE = "text/plain;charset=UTF-8".toMediaType()
