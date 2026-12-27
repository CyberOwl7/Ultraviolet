package app.ultraviolet.session

import android.content.Context
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import app.ultraviolet.debug.DebugLog
import app.ultraviolet.di.AppScope
import app.ultraviolet.storage.guardedDataStore
import app.ultraviolet.twitch.TwitchApiException
import app.ultraviolet.twitch.TwitchJson
import app.ultraviolet.twitch.auth.DeviceCodeAuth
import app.ultraviolet.twitch.auth.Scopes
import app.ultraviolet.twitch.auth.TokenProvider
import app.ultraviolet.twitch.auth.TokenSet
import app.ultraviolet.twitch.catching
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton

@Serializable
data class Account(val userId: String, val login: String, val displayName: String, val profileImageUrl: String)

sealed interface SessionState {
    data object Loading : SessionState
    data object LoggedOut : SessionState
    /** No Twitch account: watching and reading chat only ("Continue without login"). */
    data object Guest : SessionState
    data class LoggedIn(val account: Account, val missingScopes: List<String>) : SessionState
}

/**
 * The logged-in Twitch account and its tokens (encrypted at rest). Refreshes the access token before it expires
 * and after Twitch rejects it, and validates it every hour while the app runs, as Twitch requires.
 */
@Singleton
class SessionStore @Inject constructor(
    @ApplicationContext context: Context,
    private val auth: DeviceCodeAuth,
    private val cipher: TokenCipher,
    @AppScope private val scope: CoroutineScope,
) : TokenProvider {
    private val store = guardedDataStore(context, "session")
    private val key = sessionKey
    private val guestKey = booleanPreferencesKey(ParkedAccounts.GUEST)
    /**
     * The account whose data (web login, streaks, follows…) is on the phone. Kept when Twitch ends the login by
     * itself ([expire]), so a login with another account afterwards can clear that data first; gone with [signOut].
     */
    private val lastUserKey = stringPreferencesKey(ParkedAccounts.LAST_USER)
    /** That account's name and picture, to show it by while its login is over or another account is in use. */
    private val lastAccountKey = accountKey
    @Volatile private var guest = false
    private val mutex = Mutex()
    private var current: Stored? = null

    private val _state = MutableStateFlow<SessionState>(SessionState.Loading)
    val state: StateFlow<SessionState> = _state.asStateFlow()

    val account: Account? get() = (state.value as? SessionState.LoggedIn)?.account

    private val _expired = MutableStateFlow<String?>(null)
    /**
     * The display name of an account whose login Twitch stopped accepting while the app ran (expired after 30 days
     * unused, revoked under Connections, password changed): the login screen asks gently to log in again instead
     * of just appearing. Null otherwise.
     */
    val expiredAccount: StateFlow<String?> = _expired.asStateFlow()

    fun expiredNoticeShown() { _expired.value = null }

    private val _finishingLogin = MutableStateFlow(false)
    /**
     * A login just made is kept already, but the login screen still has its last step on ([LoginSetup]): the start
     * screen waits for it. In memory only, so an app closed meanwhile simply starts logged in.
     */
    val finishingLogin: StateFlow<Boolean> = _finishingLogin.asStateFlow()

    fun setFinishingLogin(on: Boolean) { _finishingLogin.value = on }

    @Serializable
    internal data class Stored(val tokens: TokenSet, val account: Account)

    init {
        scope.launch {
            // A store that can't be read counts as logged out: the app must not sit on its loading screen for good.
            val prefs = runCatching { store.data.first() }
                .onFailure { DebugLog.warn("auth", "Stored login unreadable (${it.javaClass.simpleName})") }
                .getOrNull()
            val stored = prefs?.get(key)?.let(cipher::decrypt)?.let {
                runCatching { TwitchJson.decodeFromString<Stored>(it) }.getOrNull()
            }
            guest = prefs?.get(guestKey) ?: false
            mutex.withLock { current = stored }
            publish(stored)
            // Logins kept before lastUserKey existed: note the account now, so a later expiry still knows it.
            if (stored != null && (prefs?.get(lastUserKey) == null || prefs[lastAccountKey] == null)) store.edit { it.noteAccount(stored.account) }
            // Its login is over (it ended by itself, here or while another account was in use): said on the login screen.
            if (stored == null) prefs?.get(lastAccountKey)?.let(::decodeAccount)?.let { _expired.value = it.displayName }
            if (stored != null) validateEveryHour()
        }
    }

    suspend fun signIn(tokens: TokenSet, account: Account) {
        _expired.value = null
        DebugLog.log("auth", "Logged in (${tokens.scopes.size} scopes, ${Scopes.missingFrom(tokens.scopes).size} missing)")
        setGuest(false)
        mutex.withLock { save(Stored(tokens, account)) }
        store.edit { it.noteAccount(account) }
        validateEveryHour()
    }

    /**
     * The user ID of the account whose data is still on the phone: the logged-in one, or the last one when Twitch
     * ended its login by itself (expired, revoked). Null after a logout or before the first login.
     */
    suspend fun lastUserId(): String? = mutex.withLock { current?.account?.userId } ?: store.data.first()[lastUserKey]

    /** Use the app without an account. Logging in later replaces this. */
    suspend fun continueAsGuest() {
        _expired.value = null
        setGuest(true)
        mutex.withLock { publish(current) }
    }

    /** From guest mode back to the login screen. */
    suspend fun leaveGuest() {
        setGuest(false)
        mutex.withLock { publish(current) }
    }

    private suspend fun setGuest(on: Boolean) {
        guest = on
        store.edit { it[guestKey] = on }
    }

    suspend fun signOut() {
        val token = mutex.withLock {
            val t = current?.tokens?.accessToken
            save(null)
            t
        }
        store.edit {
            it.remove(lastUserKey)
            it.remove(lastAccountKey)
        }
        token?.let { auth.revoke(it) }
    }

    /** True when the login's token has all of [scopes] (e.g. [Scopes.ircChat], which older logins lack). */
    suspend fun hasScopes(scopes: List<String>): Boolean = mutex.withLock { current?.tokens?.scopes?.containsAll(scopes) == true }

    override suspend fun accessToken(): String? {
        val tokens = mutex.withLock { current?.tokens } ?: return null
        val expiresSoon = tokens.expiresAtEpochSeconds - nowSeconds() < REFRESH_AHEAD_SECONDS
        return if (expiresSoon && tokens.refreshToken != null) {
            refresh(tokens.accessToken) ?: tokens.accessToken
        } else {
            tokens.accessToken
        }
    }

    /**
     * A 401 isn't always about the token (a missing scope, another user's ID in the request). A refresh token works
     * once, and every exchange is a chance to lose the login, so Twitch is asked first whether the token is still good:
     * then there is nothing to refresh and the request's own error stands.
     */
    override suspend fun refreshAfterRejection(rejected: String): String? {
        val inUse = mutex.withLock { current?.tokens?.accessToken }
        if (inUse == rejected && catching { auth.validate(rejected) }.getOrNull() != null) return null
        return refresh(rejected)
    }

    /**
     * Refreshes unless another caller already did; logs out when Twitch no longer accepts the refresh token.
     *
     * The exchange and the keeping of its answer can't be cancelled: a refresh token works once, so a caller going
     * away (a screen closing, a job stopped) after Twitch took it but before the new one is stored would leave a
     * spent token behind, and the next refresh would end the login.
     */
    private suspend fun refresh(stale: String): String? = mutex.withLock {
        val stored = current ?: return null
        if (stored.tokens.accessToken != stale) return stored.tokens.accessToken
        val refreshToken = stored.tokens.refreshToken ?: run { expire(stored); return null }
        withContext(NonCancellable) {
            try {
                val fresh = auth.refresh(refreshToken)
                try {
                    save(stored.copy(tokens = fresh))
                } catch (e: Exception) {
                    // Not written (storage, Keystore): the new tokens still serve this run (save sets them first).
                    DebugLog.warn("auth", "Refreshed token not stored (${e.javaClass.simpleName})")
                }
                DebugLog.log("auth", "Token refreshed")
                fresh.accessToken
            } catch (e: TwitchApiException) {
                DebugLog.warn("auth", "Refresh refused (${e.status})")
                if (e.status == 400 || e.status == 401) expire(stored)
                null
            } catch (e: IOException) {
                DebugLog.warn("auth", "Refresh failed, keeping the login (${e.javaClass.simpleName})")
                null // offline: keep the session, try again later
            }
        }
    }

    /** Must hold [mutex]. Twitch no longer accepts this login: log out and say why on the login screen. */
    private suspend fun expire(stored: Stored) {
        _expired.value = stored.account.displayName
        save(null)
    }

    /** One hourly check at a time (signIn runs on another thread than the start-up's). */
    private val validating = java.util.concurrent.atomic.AtomicBoolean(false)

    private fun validateEveryHour() {
        if (!validating.compareAndSet(false, true)) return
        scope.launch {
            while (true) {
                val token = mutex.withLock { current?.tokens?.accessToken } ?: break
                val owner = runCatching { auth.validate(token) }
                val granted = owner.getOrNull()
                if (owner.isSuccess && granted == null) {
                    DebugLog.warn("auth", "Validation: token rejected, refreshing")
                    refresh(token) // rejected
                } else if (granted != null) {
                    updateScopes(token, granted.scopes)
                } else {
                    DebugLog.warn("auth", "Validation failed (${owner.exceptionOrNull()?.let(DebugLog::kind)})")
                }
                delay(60 * 60 * 1000L)
            }
            validating.set(false)
        }
    }

    /**
     * Keeps the scopes Twitch says the token has (`/oauth2/validate`), so a login that lacks scopes added in a newer
     * version (Scopes.all) is noticed and the start screen offers a one-tap login again.
     */
    private suspend fun updateScopes(token: String, granted: List<String>) = mutex.withLock {
        val stored = current ?: return@withLock
        if (stored.tokens.accessToken != token || stored.tokens.scopes.toSet() == granted.toSet()) return@withLock
        DebugLog.log("auth", "Validation: ${granted.size} scopes, ${Scopes.missingFrom(granted).size} missing")
        save(stored.copy(tokens = stored.tokens.copy(scopes = granted)))
    }

    /**
     * Runs [block] while no token is being exchanged, nor can be until it is done: a refresh token works once, so one
     * spent by an app that then ends before it kept the new one would cost the login.
     */
    suspend fun <T> undisturbed(block: suspend () -> T): T = mutex.withLock { block() }

    private fun MutablePreferences.noteAccount(account: Account) {
        this[lastUserKey] = account.userId
        this[lastAccountKey] = TwitchJson.encodeToString(Account.serializer(), account)
    }

    /** Must hold [mutex]. */
    private suspend fun save(stored: Stored?) {
        current = stored
        store.edit { prefs ->
            if (stored == null) prefs.remove(key) else prefs[key] = cipher.encrypt(TwitchJson.encodeToString(Stored.serializer(), stored))
        }
        publish(stored)
    }

    private fun publish(stored: Stored?) {
        _state.value = if (stored == null) {
            if (guest) SessionState.Guest else SessionState.LoggedOut
        } else {
            SessionState.LoggedIn(stored.account, Scopes.missingFrom(stored.tokens.scopes))
        }
    }

    private fun nowSeconds() = System.currentTimeMillis() / 1000

    internal companion object {
        private const val REFRESH_AHEAD_SECONDS = 5 * 60

        // Also read and written in the stores of parked accounts (AccountSwitcher).
        val sessionKey = stringPreferencesKey("session")
        val accountKey = stringPreferencesKey("last_account")

        fun decodeAccount(json: String): Account? = runCatching { TwitchJson.decodeFromString<Account>(json) }.getOrNull()
    }
}
