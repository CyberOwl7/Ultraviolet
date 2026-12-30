package app.ultraviolet.session

import android.content.Context
import app.ultraviolet.debug.DebugLog
import app.ultraviolet.di.AppScope
import app.ultraviolet.twitch.TwitchApiException
import app.ultraviolet.twitch.TwitchJson
import app.ultraviolet.twitch.auth.DeviceCodeAuth
import app.ultraviolet.twitch.catching
import app.ultraviolet.twitch.orElse
import app.ultraviolet.ui.common.restartApp
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.abs

/** An account logged in here but not in use. [loggedIn] false: its login is over, its records are still here. */
data class OtherAccount(val account: Account, val loggedIn: Boolean)

/**
 * Several accounts on one phone, one of them in use: switching without logging out ([ParkedAccounts] has the files and
 * how they are swapped). The app starts anew for it, so nothing in memory can mix two accounts up.
 */
@Singleton
class AccountSwitcher @Inject constructor(
    @ApplicationContext private val context: Context,
    private val session: SessionStore,
    private val tvLogin: TvLoginStore,
    private val cleanup: AccountCleanup,
    private val auth: DeviceCodeAuth,
    private val cipher: TokenCipher,
    @AppScope private val scope: CoroutineScope,
) {
    private val parked = ParkedAccounts(context.filesDir)
    /** Held while a parked account's login is renewed or removed, and for good once the app restarts. */
    private val changing = Mutex()

    private val _others = MutableStateFlow<List<OtherAccount>>(emptyList())
    /** The accounts that can be switched to, by name. */
    val others: StateFlow<List<OtherAccount>> = _others.asStateFlow()

    private val _switching = MutableStateFlow(false)
    /** The app is about to start anew. */
    val switching: StateFlow<Boolean> = _switching.asStateFlow()

    /** From UltravioletApp.onCreate. */
    fun start() {
        scope.launch {
            read()
            delay(START_WAIT_MS)
            while (true) {
                changing.withLock { renewLogins() }
                delay(LOOK_EVERY_MS)
            }
        }
    }

    private suspend fun read() {
        _others.value = withContext(Dispatchers.IO) {
            parked.ids().map { id ->
                val prefs = parked.store(id, ParkedAccounts.SESSION)
                val account = prefs?.get(SessionStore.accountKey)?.let(SessionStore::decodeAccount) ?: Account(id, id, id, "")
                OtherAccount(account, loggedIn = prefs?.get(SessionStore.sessionKey) != null)
            }.sortedBy { it.account.displayName.lowercase() }
        }
    }

    fun isParked(userId: String): Boolean = parked.has(userId)

    /** Uses the account [userId] instead of the one in use, which stays logged in; null: the login screen, to add one. */
    fun switchTo(userId: String?) {
        if (!_switching.compareAndSet(expect = false, update = true)) return
        DebugLog.log(TAG, if (userId == null) "Another account is added" else "Switching accounts")
        scope.launch {
            catching {
                changing.withLock {
                    cleanup.beforeSwitch()
                    restart { parked.request(userId) }
                }
            }.orElse { e -> DebugLog.error(TAG, "Not switched (${DebugLog.kind(e)})") }
            // Still here: it didn't work.
            catching { withContext(Dispatchers.IO) { parked.cancel() } }.orElse { }
            _switching.value = false
        }
    }

    /**
     * The account just logged in was parked here all along ([isParked]): starts the app anew, which gives it back its
     * records and keeps the new login.
     */
    suspend fun rejoin() {
        DebugLog.log(TAG, "The account that logged in has records here")
        catching { changing.withLock { restart {} } }.orElse { e -> DebugLog.error(TAG, "Not restarted (${DebugLog.kind(e)})") }
    }

    private suspend fun restart(prepare: () -> Unit) = session.undisturbed {
        tvLogin.undisturbed {
            withContext(Dispatchers.IO) { prepare() }
            withContext(Dispatchers.Main) { restartApp(context) }
        }
    }

    /** Logs a parked account out and deletes what is kept of it here. */
    fun remove(userId: String) = scope.launch {
        changing.withLock {
            val login = login(userId)
            val tv = parked.store(userId, ParkedAccounts.TV)
            withContext(Dispatchers.IO) { parked.delete(userId) }
            read()
            DebugLog.log(TAG, "An account that wasn't in use was logged out")
            login?.let { auth.revoke(it.tokens.accessToken) }
            tv?.let { tvLogin.revokeParked(it) }
        }
    }

    private fun login(userId: String): SessionStore.Stored? =
        parked.store(userId, ParkedAccounts.SESSION)?.get(SessionStore.sessionKey)?.let(cipher::decrypt)
            ?.let { runCatching { TwitchJson.decodeFromString<SessionStore.Stored>(it) }.getOrNull() }

    /** Twitch ends a login that isn't used for 30 days: the parked ones are renewed every [RENEW_MS]. */
    private suspend fun renewLogins() = withContext(Dispatchers.IO) {
        for (id in parked.ids()) {
            if (due(id, ParkedAccounts.SESSION)) catching { renewLogin(id) }.orElse { e -> DebugLog.warn(TAG, "Parked login not renewed (${DebugLog.kind(e)})") }
            if (due(id, ParkedAccounts.TV)) {
                catching {
                    parked.store(id, ParkedAccounts.TV)?.let { tvLogin.renewParked(it) }?.let { parked.edit(id, ParkedAccounts.TV, it) }
                }.orElse { e -> DebugLog.warn(TAG, "Parked TV login not renewed (${DebugLog.kind(e)})") }
            }
        }
        read()
    }

    private fun due(id: String, store: String): Boolean =
        parked.writtenAt(id, store).let { it > 0 && abs(System.currentTimeMillis() - it) >= RENEW_MS }

    private suspend fun renewLogin(id: String) {
        val stored = login(id) ?: return
        val refresh = stored.tokens.refreshToken ?: return
        val fresh = try {
            auth.refresh(refresh)
        } catch (e: TwitchApiException) {
            if (e.status != 400 && e.status != 401) throw e
            DebugLog.warn(TAG, "A parked login was refused (${e.status}): over")
            parked.edit(id, ParkedAccounts.SESSION) { it.remove(SessionStore.sessionKey) }
            return
        }
        val sealed = cipher.encrypt(TwitchJson.encodeToString(SessionStore.Stored.serializer(), stored.copy(tokens = fresh)))
        parked.edit(id, ParkedAccounts.SESSION) { it[SessionStore.sessionKey] = sealed }
    }

    private companion object {
        const val TAG = "accounts"
        /** Starting the app comes first. */
        const val START_WAIT_MS = 60_000L
        const val LOOK_EVERY_MS = 6 * 60 * 60_000L
        const val RENEW_MS = 7 * 24 * 60 * 60_000L
    }
}
