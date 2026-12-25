package app.ultraviolet.session

import app.ultraviolet.debug.DebugLog
import app.ultraviolet.twitch.gql.TvGqlRouting
import okhttp3.Interceptor
import okhttp3.Response
import okio.Buffer

/**
 * Sends the integrity-guarded GQL mutations ([TvGqlRouting.routes]) with the Android TV login first, when there is
 * one for the app's account: Twitch's TV client ID and its token instead of the website's, no integrity token. When
 * Twitch refuses that ([TvGqlRouting.refused]), the original request goes out unchanged, so the usual way (integrity
 * token, Twitch's page) still follows. Only signed-in requests to gql.twitch.tv are touched, and only when the app's
 * login, the twitch.tv login and the TV login are all one account: otherwise a follow or a claim made as the twitch.tv
 * account would land on the other one.
 */
class TvGqlInterceptor(private val tv: dagger.Lazy<TvLoginStore>, private val web: dagger.Lazy<WebLoginStore>) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        if (request.method != "POST" || request.url.host != "gql.twitch.tv" || request.header("Authorization") == null) {
            return chain.proceed(request)
        }
        val store = tv.get()
        val account = store.currentAccount()
        if (account == null || !account.login.equals(web.get().login.value, ignoreCase = true)) return chain.proceed(request)
        val token = store.tokenFor(account.userId) ?: return chain.proceed(request)
        val body = request.body ?: return chain.proceed(request)
        if (body.contentLength() > MAX_BODY) return chain.proceed(request)
        val text = Buffer().also { body.writeTo(it) }.readUtf8()
        if (!TvGqlRouting.routes(text)) return chain.proceed(request)
        val viaTv = request.newBuilder()
            .header("Client-ID", TvGqlRouting.ANDROID_TV_CLIENT_ID)
            .header("Authorization", "OAuth $token")
            .removeHeader("Client-Integrity")
            .removeHeader("User-Agent") // that of the page the integrity token is from
            .build()
        val response = chain.proceed(viaTv)
        val peek = runCatching { response.peekBody(PEEK).string() }.getOrDefault("")
        if (!TvGqlRouting.refused(response.code, peek)) {
            DebugLog.log(TAG, "Mutation sent with the TV login")
            return response
        }
        response.close()
        DebugLog.warn(TAG, "Twitch refused the TV login for a mutation (HTTP ${response.code}); the usual way")
        return chain.proceed(request)
    }

    private companion object {
        const val TAG = "auth"
        const val MAX_BODY = 64 * 1024L
        const val PEEK = 64 * 1024L
    }
}
