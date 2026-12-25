package app.ultraviolet.twitch.check

import app.ultraviolet.twitch.TwitchJson
import app.ultraviolet.twitch.gql.DropsGql
import app.ultraviolet.twitch.obj
import app.ultraviolet.twitch.objects
import app.ultraviolet.twitch.playback.PlaybackResolver
import app.ultraviolet.twitch.publicapi.ChannelProfileGql
import app.ultraviolet.twitch.publicapi.ViewerGql
import app.ultraviolet.twitch.str
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okio.Buffer
import java.io.IOException

/** The request would change something on the account and can't be rehearsed, so it wasn't sent. */
class NotSentException(what: String) : IOException("Not sent by the check: $what")

/**
 * This client for the Twitch check: it can only read. Every GET goes out, and of the website API's POSTs the queries;
 * anything else ends in a [NotSentException] before it leaves the phone. So a check that calls the wrong thing by
 * mistake still can't spend points, follow someone or write in chat.
 */
fun OkHttpClient.readOnly(): OkHttpClient = newBuilder().addInterceptor(SafeRequests(rehearse = null)).build()

/**
 * Asks Twitch whether it would still take a change (a follow, a claim, a redeem), without the change happening.
 *
 * The app's own code makes the request, which is then altered on its way out so that Twitch can't carry it out: the
 * mutation gets `@include(if: $uvDryRun)` and that variable, which must be true or false, is an empty list. Twitch
 * checks a request before it runs any of it: first its fields, then its variables in their order. So it names a field or an
 * input it no longer has, and when all of that is right it stops at the last variable. (Tried on gql.twitch.tv, signed
 * out, on Dec 24 2026.) One of the website's stored mutations is sent without its input, which is refused the same
 * way: that shows whether Twitch still has it stored.
 *
 * It can't show whether Twitch would ask for its integrity check: that comes when a request is run ([IntegrityProbe]).
 */
class DryRun(private val http: OkHttpClient) {
    /**
     * [send] makes the change with the client it gets; give it IDs that don't exist all the same. Null when Twitch knows the
     * request and takes everything in it, else what is wrong with it.
     */
    suspend fun of(send: suspend (OkHttpClient) -> Unit): Trouble? {
        // The last answer counts: some changes are asked for another way when the first is refused.
        var asked = false
        var last: Trouble? = null
        send(http.newBuilder().addInterceptor(SafeRequests(rehearse = { asked = true; last = it })).build())
        return if (asked) last else Trouble(Trouble.Kind.Unknown, "Nothing was sent")
    }
}

/** Lets reads through; hands changes that it could make harmless to [rehearse] (null: refuses those too). */
internal class SafeRequests(private val rehearse: ((Trouble?) -> Unit)?) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        if (request.method == "GET" || request.method == "HEAD") return chain.proceed(request)
        val body = request.body?.takeIf { request.method == "POST" }?.let(::gql) ?: throw NotSentException("${request.method} request")
        if (isRead(body)) return chain.proceed(request)
        val harmless = if (rehearse == null) null else harmless(body)
        if (harmless == null) throw NotSentException(body.str("operationName") ?: "a change")
        val answer = try {
            chain.proceed(request.with(harmless))
        } catch (e: IOException) {
            rehearse?.invoke(Trouble.of(e))
            throw e
        }
        rehearse?.invoke(judge(answer.code, answer.peekBody(PEEK).string()))
        return answer
    }

    private fun Request.with(body: JsonObject): Request =
        newBuilder().post(body.toString().toRequestBody(this.body?.contentType())).build()

    private fun gql(body: RequestBody): JsonObject? {
        val text = Buffer().also { body.writeTo(it) }.readUtf8()
        return runCatching { TwitchJson.parseToJsonElement(text) as? JsonObject }.getOrNull()?.takeIf { it.str("query") != null || hash(it) != null }
    }

    companion object {
        private const val PEEK = 256 * 1024L
        const val VARIABLE = "uvDryRun"

        /** The website's stored queries the app reads with. A hash is one fixed request, whatever name is sent with it. */
        private val STORED_READS = setOf(
            ViewerGql.CHANNEL_POINTS_HASH, ViewerGql.REWARD_LIST_HASH, ChannelProfileGql.SIDE_NAV_HASH,
            DropsGql.INVENTORY_HASH, DropsGql.DASHBOARD_HASH, DropsGql.CURRENT_SESSION_HASH, PlaybackResolver.PERSISTED_QUERY_HASH,
        )

        /** The stored mutations the app sends; each has an input it can't be run without. */
        private val STORED_CHANGES = ViewerGql.POWER_UP_HASHES + ViewerGql.CLAIM_HASH + DropsGql.CLAIM_HASH

        private fun hash(body: JsonObject): String? = body.obj("extensions")?.obj("persistedQuery")?.str("sha256Hash")

        private val CHANGES = Regex("""\b(mutation|subscription)\b""")

        /** A query, or a stored one known to be one. When in doubt, it isn't. */
        fun isRead(body: JsonObject): Boolean {
            val query = body.str("query")
            val hash = hash(body) ?: return query != null && !CHANGES.containsMatchIn(query)
            return hash in STORED_READS && (query == null || !CHANGES.containsMatchIn(query))
        }

        private val MUTATION = Regex("""^\s*mutation(\s+\w+)?\s*(\([^()]*\))?\s*\{\s*(\w+)\s*(\([^()]*\))?\s*(?=\{)""")

        /** [body] so that Twitch checks it but can't run it; null when it isn't one change in the shape the app writes them. */
        fun harmless(body: JsonObject): JsonObject? {
            val query = body.str("query")
            val hash = hash(body)
            if (query == null) return if (hash in STORED_CHANGES) JsonObject(body + ("variables" to JsonObject(emptyMap()))) else null
            if (hash != null) return null
            val head = MUTATION.find(query) ?: return null
            // One change and nothing after it: what follows its fields is the end.
            if (query.substring(closing(query, head.range.last + 1) ?: return null).trim() != "}") return null
            val (name, declared, field, input) = head.destructured
            val variables = if (declared.isEmpty()) "(\$$VARIABLE: Boolean!)" else declared.dropLast(1) + ", \$$VARIABLE: Boolean!)"
            val text = "mutation$name$variables { $field$input @include(if: \$$VARIABLE) " + query.substring(head.range.last + 1)
            // After the change's own variables, which Twitch reads first.
            val values = JsonObject(body.obj("variables").orEmpty() - VARIABLE + (VARIABLE to JsonArray(emptyList())))
            return JsonObject(body + ("query" to JsonPrimitive(text)) + ("variables" to values))
        }

        /** Where the braces opened at [from] have closed; null when they don't. */
        private fun closing(text: String, from: Int): Int? {
            var depth = 0
            for (i in from until text.length) when (text[i]) {
                '{' -> depth++
                '}' -> if (--depth == 0) return i + 1
            }
            return null
        }

        /** What the answer to a [harmless] request says; null when Twitch would have taken it. */
        fun judge(status: Int, text: String): Trouble? {
            val root = runCatching { TwitchJson.parseToJsonElement(text) as? JsonObject }.getOrNull()
            if (status !in 200..299 || root == null) return Trouble.inAnswer(status, text) ?: Trouble(Trouble.Kind.Unknown, "Unexpected answer from Twitch")
            val errors = root.objects("errors").map { it.str("message").orEmpty() }
            // What was made wrong on purpose is all there should be.
            val other = errors.firstOrNull { VARIABLE !in it && !MISSING_INPUT.containsMatchIn(it) }
            return when {
                other != null -> Trouble.answered(status, other.take(200))
                errors.isEmpty() -> Trouble(Trouble.Kind.Unknown, "Twitch didn't check it")
                else -> null
            }
        }

        private val MISSING_INPUT = Regex("""^Variable "\${'$'}\w+" of required type "\w+!" was not provided""")
    }
}
