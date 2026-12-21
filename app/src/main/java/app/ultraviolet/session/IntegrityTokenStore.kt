package app.ultraviolet.session

import android.content.Context
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStoreFile
import app.ultraviolet.debug.DebugLog
import app.ultraviolet.di.AppScope
import app.ultraviolet.twitch.TwitchJson
import app.ultraviolet.twitch.gql.IntegrityToken
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Opt-in test (Settings › Experimental, with the twitch.tv login; off by default): while a signed-in Twitch page is open, the
 * `Client-Integrity` token Twitch's own scripts attach to their gql.twitch.tv requests is copied here, and the app's
 * follow, unfollow, bonus claim and redeem send it along (GqlFollows, ViewerGql). Only read from the page's request
 * headers: nothing is injected into or changed in the page. The token is tied to the twitch.tv account, so it is
 * stored encrypted with the account it came from and only used while that account is the web login; turning the
 * test off forgets it.
 */
@Singleton
class IntegrityTokenStore @Inject constructor(
    @ApplicationContext context: Context,
    private val cipher: TokenCipher,
    private val webLogin: WebLoginStore,
    @AppScope private val scope: CoroutineScope,
) {
    /** A copied token, the twitch.tv account it belongs to and when it was copied (epoch millis). */
    data class Copied(val token: IntegrityToken, val login: String?, val copiedAt: Long)

    private val store = PreferenceDataStoreFactory.create { context.preferencesDataStoreFile("integrity_test") }
    private val enabledKey = booleanPreferencesKey("enabled")
    private val copiedKey = stringPreferencesKey("copied")

    private val _enabled = MutableStateFlow(false)
    val enabled: StateFlow<Boolean> = _enabled.asStateFlow()

    private val _copied = MutableStateFlow<Copied?>(null)
    val copied: StateFlow<Copied?> = _copied.asStateFlow()

    @Volatile private var sawTokenRequest = false

    init {
        scope.launch {
            val prefs = store.data.first()
            _enabled.value = prefs[enabledKey] == true
            _copied.value = prefs[copiedKey]?.let(cipher::decrypt)?.let { decode(it) }
        }
        // Logged out of twitch.tv (also with the whole app login): the account's token goes with it.
        scope.launch {
            var last: String? = null
            webLogin.login.collect { now ->
                if (last != null && now == null) forget()
                last = now
            }
        }
    }

    /** For the GQL mutations (any thread): the token when the test is on, unexpired and the web login's own. */
    fun current(): IntegrityToken? {
        if (!_enabled.value) return null
        val c = _copied.value ?: return null
        if (c.login != webLogin.login.value || !c.token.usable()) return null
        DebugLog.log("integrity", "Sending the copied integrity token (from ${time(c.copiedAt)}) with a GQL mutation")
        return c.token
    }

    /** A signed-in Twitch page sent a request to gql.twitch.tv (WebView thread): copy its token, if any. */
    fun pageRequest(path: String?, headers: Map<String, String>, pageUserAgent: String?) {
        if (!_enabled.value) return
        if (path == "/integrity" && !sawTokenRequest) {
            sawTokenRequest = true
            DebugLog.log("integrity", "Twitch's page asked gql.twitch.tv for an integrity token")
        }
        val token = IntegrityToken.fromRequestHeaders(headers, pageUserAgent) ?: return
        val login = webLogin.login.value
        val old = _copied.value
        if (old != null && old.token.token == token.token && old.login == login) return
        val copied = Copied(token, login, System.currentTimeMillis())
        _copied.value = copied
        DebugLog.log(
            "integrity",
            "Copied an integrity token from Twitch's page (client ${token.clientId}, device ID ${if (token.deviceId != null) "yes" else "no"}, " +
                "expires ${token.expiresAt?.let { time(it) } ?: "unknown"})",
        )
        // What is copied when the write runs, not when it was asked for: a token forgotten meanwhile (logged out
        // of twitch.tv, the test turned off) is not put back into the store behind that.
        scope.launch {
            store.edit { p ->
                val now = _copied.value
                if (now == null) p.remove(copiedKey) else p[copiedKey] = cipher.encrypt(encode(now))
            }
        }
    }

    suspend fun setEnabled(on: Boolean) {
        _enabled.value = on
        if (!on) _copied.value = null
        store.edit {
            it[enabledKey] = on
            if (!on) it.remove(copiedKey)
        }
        DebugLog.log("integrity", "Integrity token test ${if (on) "on" else "off"}")
    }

    suspend fun forget() {
        _copied.value = null
        store.edit { it.remove(copiedKey) }
        DebugLog.log("integrity", "Copied integrity token forgotten")
    }

    private fun time(millis: Long): String =
        java.text.DateFormat.getTimeInstance(java.text.DateFormat.SHORT).format(java.util.Date(millis))

    private fun encode(c: Copied): String = buildJsonObject {
        put("token", c.token.token)
        put("clientId", c.token.clientId)
        c.token.deviceId?.let { put("deviceId", it) }
        c.token.userAgent?.let { put("userAgent", it) }
        c.token.expiresAt?.let { put("expiresAt", it) }
        c.login?.let { put("login", it) }
        put("copiedAt", c.copiedAt)
    }.toString()

    private fun decode(text: String): Copied? = runCatching {
        val o = TwitchJson.parseToJsonElement(text).jsonObject
        fun s(k: String) = o[k]?.jsonPrimitive?.contentOrNull
        fun l(k: String) = o[k]?.jsonPrimitive?.longOrNull
        Copied(IntegrityToken(s("token")!!, s("clientId")!!, s("deviceId"), s("userAgent"), l("expiresAt")), s("login"), l("copiedAt") ?: 0)
    }.getOrNull()
}
