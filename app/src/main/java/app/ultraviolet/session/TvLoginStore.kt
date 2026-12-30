package app.ultraviolet.session

import android.content.Context
import androidx.annotation.StringRes
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import app.ultraviolet.R
import app.ultraviolet.debug.DebugLog
import app.ultraviolet.di.AppScope
import app.ultraviolet.storage.guardedDataStore
import app.ultraviolet.twitch.auth.DeviceCode
import app.ultraviolet.twitch.auth.DeviceCodeAuth
import app.ultraviolet.twitch.auth.DeviceCodeResult
import app.ultraviolet.twitch.catching
import app.ultraviolet.twitch.orElse
import app.ultraviolet.twitch.gql.TvGqlRouting
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.OkHttpClient
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The optional Android TV login: a token for Twitch's own Android TV client (device-code flow, approved on
 * twitch.tv/activate while signed in), which the app's HTTP client sends with the integrity-guarded GQL mutations
 * first (TvGqlRouting, TvGqlInterceptor). Same account as the app's login only. Stored encrypted (TokenCipher),
 * refreshed before it expires, sent only to Twitch.
 */
@Singleton
class TvLoginStore @Inject constructor(
    @ApplicationContext private val context: Context,
    private val cipher: TokenCipher,
    http: OkHttpClient,
    private val session: dagger.Lazy<SessionStore>,
    @AppScope private val scope: CoroutineScope,
) {
    private val auth = DeviceCodeAuth(http, TvGqlRouting.ANDROID_TV_CLIENT_ID)
    private val store = guardedDataStore(context, "tv_session")
    private val tokenKey = stringPreferencesKey("token")
    private val refreshKey = stringPreferencesKey("refresh")
    private val expiresKey = longPreferencesKey("expires")
    private val userKey = stringPreferencesKey("user_id")
    private val loginKey = stringPreferencesKey("login")

    /** The token, for the interceptor (read on OkHttp's threads); null when there is none or it's another account's. */
    @Volatile var token: String? = null
        private set
    @Volatile private var userId: String? = null
    /** Held while the login is replaced or removed: a refresh can't store its token behind a logout. */
    private val changing = Mutex()
    /** Held while the refresh token is exchanged, until the new one is stored. Before [changing], never the other way round. */
    private val exchanging = Mutex()

    private val _login = MutableStateFlow<String?>(null)
    /** The account the TV login belongs to, or null. */
    val login: StateFlow<String?> = _login.asStateFlow()

    init {
        scope.launch {
            val p = store.data.first()
            token = p[tokenKey]?.let(cipher::decrypt)
            userId = p[userKey]
            _login.value = if (token != null) p[loginKey] else null
            keepFresh()
        }
    }

    /** The token, when it belongs to [accountUserId] (the app's login). */
    fun tokenFor(accountUserId: String?): String? = token?.takeIf { accountUserId != null && userId == accountUserId }

    fun currentAccount(): Account? = session.get().account

    fun currentAccountId(): String? = currentAccount()?.userId

    /** Starts the device-code flow for the TV client: the code to approve on twitch.tv/activate. */
    suspend fun start(): DeviceCode = auth.start(SCOPES)

    /** Waits for [code]'s approval and keeps the token when it's the app login's account. Returns the account or an error. */
    suspend fun await(code: DeviceCode): Result<String> {
        val result = auth.awaitApproval(code, SCOPES)
        val tokens = when (result) {
            is DeviceCodeResult.Success -> result.tokens
            DeviceCodeResult.Denied -> return failure(R.string.login_declined)
            DeviceCodeResult.Expired -> return failure(R.string.login_code_expired)
        }
        val owner = auth.validate(tokens.accessToken) ?: return failure(R.string.tv_login_refused)
        val account = currentAccountId()
        if (account != null && owner.userId != account) {
            runCatching { auth.revoke(tokens.accessToken) }
            return failure(R.string.tv_login_other_account)
        }
        changing.withLock { save(tokens.accessToken, tokens.refreshToken, tokens.expiresAtEpochSeconds, owner.userId, owner.login) }
        DebugLog.log(TAG, "TV login kept")
        return Result.success(owner.login)
    }

    private fun failure(@StringRes why: Int) = Result.failure<String>(IllegalStateException(context.getString(why)))

    suspend fun clear() {
        val old = changing.withLock { token.also { forget() } }
        // Gone here first, then revoked at Twitch on the side: a logout doesn't wait for a slow or missing connection.
        if (old != null) scope.launch { auth.revoke(old) }
    }

    /** Under [changing]. In memory first, so nothing uses the token while the write is pending. */
    private suspend fun forget() {
        token = null
        userId = null
        _login.value = null
        store.edit { it.clear() }
    }

    /** Under [changing]. */
    private suspend fun save(access: String, refresh: String?, expires: Long, user: String, login: String) {
        store.edit {
            it[tokenKey] = cipher.encrypt(access)
            if (refresh != null) it[refreshKey] = cipher.encrypt(refresh) else it.remove(refreshKey)
            it[expiresKey] = expires
            it[userKey] = user
            it[loginKey] = login
        }
        token = access
        userId = user
        _login.value = login
    }

    /** Refreshes the token a while before it expires, for as long as the app runs. */
    private suspend fun keepFresh() {
        while (true) {
            // A write that failed (storage full, keystore) is tried again the next time round.
            catching { exchanging.withLock { refreshIfDue() } }.orElse { e -> DebugLog.warn(TAG, "TV login not checked (${e.javaClass.simpleName})") }
            delay(CHECK_EVERY_MS)
        }
    }

    /** Runs [block] while the refresh token isn't being exchanged, nor can be until it is done (as SessionStore.undisturbed). */
    suspend fun <T> undisturbed(block: suspend () -> T): T = exchanging.withLock { block() }

    /** Under [exchanging]. */
    private suspend fun refreshIfDue() {
        val p = store.data.first()
        val before = token ?: return
        val expires: Long = p[expiresKey] ?: return
        val left = expires * 1000 - System.currentTimeMillis()
        if (expires <= 0 || left >= REFRESH_BEFORE_MS) return
        val refresh = p[refreshKey]?.let(cipher::decrypt) ?: return
        runCatching { auth.refresh(refresh) }
            .onSuccess { t ->
                val kept = changing.withLock {
                    (token == before).also { same ->
                        if (same) save(t.accessToken, t.refreshToken ?: refresh, t.expiresAtEpochSeconds, userId.orEmpty(), _login.value.orEmpty())
                    }
                }
                // Disconnected or logged out while Twitch answered: keeping the new token would bring the login
                // back. It goes the way of the old one.
                if (!kept) auth.revoke(t.accessToken)
            }
            .onFailure { e ->
                DebugLog.warn(TAG, "TV login not refreshed (${e.javaClass.simpleName})")
                // Expired and Twitch no longer takes it (revoked, password changed): drop it, so Settings doesn't
                // show it as connected and mutations stop trying it first.
                if (left <= 0) dropIfRejected()
            }
    }

    /** Forgets the TV login when Twitch says its token is no good (a network error keeps it). */
    private suspend fun dropIfRejected() {
        val t = token ?: return
        val owner = runCatching { auth.validate(t) }.getOrElse { return }
        if (owner != null) return
        changing.withLock {
            if (token != t) return // replaced or removed meanwhile
            DebugLog.warn(TAG, "TV login no longer accepted by Twitch: dropped")
            forget()
        }
    }

    /** Renews the TV login in [stored], another account's store as it is parked: what to change there. Null: nothing. */
    internal suspend fun renewParked(stored: Preferences): ((MutablePreferences) -> Unit)? {
        val refresh = stored[refreshKey]?.let(cipher::decrypt) ?: return null
        val t = auth.refresh(refresh)
        val access = cipher.encrypt(t.accessToken)
        val next = t.refreshToken?.let(cipher::encrypt)
        return {
            it[tokenKey] = access
            if (next != null) it[refreshKey] = next
            it[expiresKey] = t.expiresAtEpochSeconds
        }
    }

    internal suspend fun revokeParked(stored: Preferences) {
        stored[tokenKey]?.let(cipher::decrypt)?.let { auth.revoke(it) }
    }

    private companion object {
        const val TAG = "auth"
        val SCOPES = listOf("user:read:follows")
        const val REFRESH_BEFORE_MS = 30 * 60_000L
        const val CHECK_EVERY_MS = 10 * 60_000L
    }
}
