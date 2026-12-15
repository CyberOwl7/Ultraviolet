package app.ultraviolet.twitch.emotes

import app.ultraviolet.twitch.await
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * GETs [url] and returns the body, or null on 404: the emote services answer 404 for channels that never signed up,
 * which is the normal case for most channels, not a failure.
 */
internal suspend fun OkHttpClient.getOrNull(url: String, provider: EmoteProvider): String? {
    val response = newCall(Request.Builder().url(url).build()).await()
    return response.use {
        when {
            it.code == 404 -> null
            !it.isSuccessful -> throw EmoteApiException(provider, it.code)
            else -> it.body.string()
        }
    }
}

/**
 * Like [getOrNull], but sends [validators] as If-None-Match / If-Modified-Since: a 304 comes back as [NotModified],
 * otherwise the body (null on 404) with the response's own validators.
 */
internal suspend fun OkHttpClient.getIfChanged(url: String, provider: EmoteProvider, validators: Validators?): Conditional {
    val request = Request.Builder().url(url).apply {
        validators?.etag?.let { header("If-None-Match", it) }
        validators?.lastModified?.let { header("If-Modified-Since", it) }
    }.build()
    val response = newCall(request).await()
    return response.use {
        when {
            it.code == 304 -> Conditional.NotModified
            it.code == 404 -> Conditional.Body(null, Validators.None)
            !it.isSuccessful -> throw EmoteApiException(provider, it.code)
            else -> Conditional.Body(it.body.string(), Validators(it.header("ETag"), it.header("Last-Modified")))
        }
    }
}

internal sealed interface Conditional {
    data class Body(val text: String?, val validators: Validators) : Conditional
    data object NotModified : Conditional
}

/** FFZ and 7TV hand out protocol-relative URLs ("//cdn..."). */
internal fun absolute(url: String): String = if (url.startsWith("//")) "https:$url" else url

/**
 * An [EmoteSource] over HTTP that answers conditional requests: [url] says where the global (null) or a channel's
 * emotes are, [parse] reads the answer. No answer (no account on the service, or it failing) is no emotes.
 */
abstract class ConditionalEmoteSource(private val http: OkHttpClient) : EmoteSource {
    protected abstract fun url(twitchUserId: String?): String

    protected abstract fun parse(twitchUserId: String?, body: String): List<Emote>

    override suspend fun global(): List<Emote> =
        http.getOrNull(url(null), provider)?.let { parse(null, it) }.orEmpty()

    override suspend fun channel(twitchUserId: String): List<Emote> =
        http.getOrNull(url(twitchUserId), provider)?.let { parse(twitchUserId, it) }.orEmpty()

    override suspend fun fetchIfChanged(twitchUserId: String?, validators: Validators?): Fetched =
        when (val r = http.getIfChanged(url(twitchUserId), provider, validators)) {
            Conditional.NotModified -> Fetched.NotModified
            is Conditional.Body -> Fetched.Fresh(r.text?.let { parse(twitchUserId, it) }.orEmpty(), r.validators)
        }
}
