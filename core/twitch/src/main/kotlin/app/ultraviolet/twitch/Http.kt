package app.ultraviolet.twitch

import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.IOException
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

/** A Twitch API call that returned an error status. [status] is the HTTP status code. */
class TwitchApiException(val status: Int, message: String) : IOException("Twitch API error $status: $message")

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
    val (code, text) = newCall(gqlRequest(url, clientId, body, auth, headers)).await().use { it.code to it.body.string() }
    if (code !in 200..299) throw TwitchApiException(code, error(code, text))
    return text
}

/** The `data` object of a GQL answer [text]; throws [TwitchApiException] (200) when the answer has none. */
internal fun gqlData(text: String): JsonObject {
    val root = TwitchJson.parseToJsonElement(text) as? JsonObject ?: throw TwitchApiException(200, "Unexpected answer")
    return root["data"] as? JsonObject ?: throw TwitchApiException(200, "No data from Twitch")
}

private val GQL_BODY_TYPE = "text/plain;charset=UTF-8".toMediaType()
