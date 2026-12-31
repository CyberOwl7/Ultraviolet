package app.ultraviolet.ui.login

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import android.content.Context
import app.ultraviolet.BuildConfig
import app.ultraviolet.R
import app.ultraviolet.background.screenScope
import app.ultraviolet.debug.DebugLog
import app.ultraviolet.twitch.catching
import app.ultraviolet.twitch.orElse
import app.ultraviolet.ui.common.NetworkDiagnostics
import dagger.hilt.android.qualifiers.ApplicationContext
import app.ultraviolet.session.Account
import app.ultraviolet.session.LoginSetup
import app.ultraviolet.session.TvLoginStore
import app.ultraviolet.session.WebLoginHealth
import app.ultraviolet.session.AccountCleanup
import app.ultraviolet.session.AccountSwitcher
import app.ultraviolet.session.PendingLoginStore
import app.ultraviolet.session.SessionState
import app.ultraviolet.session.SessionStore
import app.ultraviolet.session.WebLoginStore
import app.ultraviolet.twitch.auth.DeviceCode
import app.ultraviolet.twitch.auth.DeviceCodeAuth
import app.ultraviolet.twitch.auth.DeviceCodeResult
import app.ultraviolet.twitch.auth.TokenProvider
import app.ultraviolet.twitch.helix.HelixClient
import app.ultraviolet.ui.weblogin.WebLoginCleanup
import app.ultraviolet.websession.WebSessionCookies
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.OkHttpClient
import javax.inject.Inject
import kotlin.coroutines.resume

sealed interface LoginUiState {
    data object MissingClientId : LoginUiState
    data object Idle : LoginUiState
    data object Starting : LoginUiState

    /**
     * Waiting for the user to approve [code]. [inApp]: on twitch.tv inside the app (a web view opens the activation
     * page with the code filled in; sign in there and tap Authorize). Otherwise in the browser, typing the code.
     */
    data class WaitingForApproval(val code: DeviceCode, val inApp: Boolean) : LoginUiState
    data object Finishing : LoginUiState

    /**
     * Logged in and kept; twitch.tv is open once more at [url] for what the login didn't bring yet (LoginSetup).
     * [signIn]: the user has to sign in there (the login was approved in the browser); otherwise one tap on Authorize.
     */
    data class LastStep(val url: String, val signIn: Boolean) : LoginUiState

    /** Logged in (the start screen takes over; a "log in again" screen closes itself). */
    data object Done : LoginUiState
    data class Failed(val message: String) : LoginUiState
}

/**
 * Logging in with Twitch's device-code flow (no client secret in the app, no redirect URL). The code is approved
 * either inside the app, in a web view on twitch.tv's own pages, or in the browser. Either way the app polls Twitch
 * (DeviceCodeAuth.awaitApproval) and keeps the code (PendingLoginStore) in case the phone closes the app meanwhile.
 *
 * One login for everything: approved in-app, the twitch.tv sign-in the user just made in the web view (its
 * "auth-token" cookie) is kept as the web login too (WebLoginStore: ad-free subs/Turbo, Bits, follows, points, drops;
 * sent only to Twitch), so no second sign-in is needed. It is kept only when it belongs to the account that approved
 * the code. The Android TV login (TvLoginStore: redeems, claims, follows and cheers without Twitch's integrity check)
 * is approved right after, in the same signed-in web view, with one more tap on Authorize ([finishSetup]). Afterwards
 * the web view's cookies and storage are wiped. Approved in the browser, the app can't see that sign-in: the same
 * last step then asks for it, once. The login is kept before that step, which can be skipped (Settings has both).
 */
@HiltViewModel
class LoginViewModel @Inject constructor(
    private val auth: DeviceCodeAuth,
    private val session: SessionStore,
    private val pending: PendingLoginStore,
    private val webLogin: WebLoginStore,
    private val tvLogin: TvLoginStore,
    private val cleanup: AccountCleanup,
    private val accounts: AccountSwitcher,
    private val http: OkHttpClient,
    @ApplicationContext private val context: Context,
) : ViewModel(screenScope()) {
    private val _state = MutableStateFlow(
        if (BuildConfig.TWITCH_CLIENT_ID.isBlank()) LoginUiState.MissingClientId else LoginUiState.Idle,
    )
    val state: StateFlow<LoginUiState> = _state.asStateFlow()

    /** Name of an account whose login expired or was revoked (the login screen explains). */
    val expiredAccount: StateFlow<String?> = session.expiredAccount

    private var job: Job? = null
    private var lastStep: Job? = null
    private val webViewWorks = WebLoginCleanup.webViewWorks()

    init {
        // The phone closed the app while the user was approving: carry on waiting for that code (in the web view,
        // whose cookies were kept, so a twitch.tv sign-in done before is still there).
        if (_state.value == LoginUiState.Idle) {
            job = viewModelScope.launch { pending.load()?.let { finishLogin(it, inApp = webViewWorks) } }
        }
        // The login screen's view model belongs to the activity, so it outlives the login it made and still says
        // Done. Logged out again in the same run (a logout, or Twitch ending the login), the screen must offer the
        // login again, not the spinner Done stands for.
        viewModelScope.launch {
            session.state.collect {
                if (it == SessionState.LoggedOut && _state.value == LoginUiState.Done) _state.value = LoginUiState.Idle
            }
        }
    }

    /** [inApp]: approve inside the app; false: in the browser with the code. */
    fun start(inApp: Boolean) {
        if (_state.value == LoginUiState.MissingClientId) return
        session.expiredNoticeShown()
        job?.cancel()
        job = viewModelScope.launch {
            _state.value = LoginUiState.Starting
            val code = catching {
                auth.start()
            }.orElse { e ->
                _state.value = LoginUiState.Failed(NetworkDiagnostics.explain(context, e))
                return@launch
            }
            // A fresh twitch.tv session for this login, so the cookie found later belongs to it.
            WebLoginCleanup.clearWebView()
            pending.save(code)
            DebugLog.log("auth", "Login started (${if (inApp && webViewWorks) "in app" else "browser"})")
            finishLogin(code, inApp && webViewWorks)
        }
    }

    /** Switch the waiting login between the web view and the browser (same code, the wait goes on). */
    fun useBrowser(browser: Boolean) {
        val s = _state.value as? LoginUiState.WaitingForApproval ?: return
        _state.value = s.copy(inApp = !browser && webViewWorks)
    }

    /** Waits for [code] to be approved, then signs in. The saved code goes once the login ends either way. */
    private suspend fun finishLogin(code: DeviceCode, inApp: Boolean) {
        catching {
            _state.value = LoginUiState.WaitingForApproval(code, inApp)
            val result = auth.awaitApproval(code)
            pending.clear()
            // The log spells the result out: a class name reads as a letter in a release build (names are shortened).
            when (result) {
                DeviceCodeResult.Denied -> {
                    DebugLog.log("auth", "Login result: denied")
                    fail(context.getString(R.string.login_declined))
                }
                DeviceCodeResult.Expired -> {
                    DebugLog.log("auth", "Login result: expired")
                    fail(context.getString(R.string.login_code_expired))
                }
                is DeviceCodeResult.Success -> {
                    DebugLog.log("auth", "Login result: approved")
                    // Read the twitch.tv cookie before the screen (and its web view) goes away. The cookies were wiped
                    // when this login started, so one found now is from a sign-in made for it (also when the user
                    // switched to the browser after signing in here).
                    val approvedInApp = (_state.value as? LoginUiState.WaitingForApproval)?.inApp ?: inApp
                    val cookie = if (webViewWorks) WebLoginCleanup.authTokenCookie() else null
                    _state.value = LoginUiState.Finishing
                    val token = result.tokens.accessToken
                    // The session isn't stored yet, so look the user up with this token directly.
                    val helix = HelixClient(http, BuildConfig.TWITCH_CLIENT_ID, object : TokenProvider {
                        override suspend fun accessToken() = token
                        override suspend fun refreshAfterRejection(rejected: String): String? = null
                    })
                    val user = helix.getUsers().first()
                    // "Log in again" renews the login; switching accounts there left open chats, moderation and
                    // multi-view with the old one. Another account is added with "Switch account" (AccountSwitcher).
                    val current = (session.state.value as? SessionState.LoggedIn)?.account
                    if (current != null && current.userId != user.id) {
                        DebugLog.log("auth", "Logged in again with another account: not kept")
                        catching { auth.revoke(token) }.orElse { }
                        fail(context.getString(R.string.accounts_relogin_other, current.displayName))
                        return@catching
                    }
                    // Another account than the one whose login expired: its web login and records go first, so
                    // a browser approval (no cookie) doesn't leave the old twitch.tv login in place.
                    cleanup.beforeLogin(user.id)
                    if (cookie != null) {
                        webLogin.save(cookie, expectedUserId = user.id)
                            .onSuccess { DebugLog.log("auth", "twitch.tv web login kept with the login") }
                            .onFailure { DebugLog.warn("auth", "twitch.tv web login not kept (${it.javaClass.simpleName})") }
                    } else if (approvedInApp) {
                        DebugLog.warn("auth", "Approved in the app, but no twitch.tv cookie found: web login unchanged")
                    }
                    // The start screen waits for the last step; a "log in again" screen is on top of it already.
                    val hold = session.state.value == SessionState.LoggedOut
                    if (hold) session.setFinishingLogin(true)
                    try {
                        session.signIn(result.tokens, Account(user.id, user.login, user.displayName, user.profileImageUrl))
                        cleanup.afterLogin()
                        // The login stands: whatever goes wrong in the last step doesn't undo it.
                        catching { finishSetup(user.id, user.login) }
                            .orElse { e -> DebugLog.warn("auth", "Login setup not finished (${DebugLog.kind(e)})") }
                        // "Add an account" with one that is here already: its records come back with a restart.
                        if (accounts.isParked(user.id)) {
                            WebSessionCookies.wipe(context)
                            accounts.rejoin()
                        }
                    } finally {
                        WebSessionCookies.wipe(context)
                        _state.value = LoginUiState.Done
                        if (hold) session.setFinishingLogin(false)
                    }
                }
            }
        }.orElse { e ->
            pending.clear()
            DebugLog.error("auth", "Login failed (${DebugLog.kind(e)})")
            fail(NetworkDiagnostics.explain(context, e))
        }
    }

    /**
     * The login's last step, in the web view that is still signed in: approve the TV login (one tap), and sign in to
     * twitch.tv when the login came from the browser. Ends when both are there, when Twitch says no, or on [skipLastStep].
     */
    private suspend fun finishSetup(userId: String, login: String) {
        if (!webViewWorks) return
        webLogin.awaitLoaded()
        val setup = LoginSetup.of(login, webLogin.login.value, WebLoginHealth.expired.value, tvLogin.tokenFor(userId) != null)
        if (!setup.needed) return
        val code = if (setup.tvLogin) {
            catching { tvLogin.start() }.orElse { e ->
                DebugLog.warn("auth", "TV login not started (${DebugLog.kind(e)})")
                null
            }
        } else {
            null
        }
        if (code == null && !setup.webLogin) return
        // Approved in the browser with a web login already on the phone: the page opens signed in with that one.
        val stored = webLogin.token
        if (!setup.webLogin && stored != null && WebLoginCleanup.authTokenCookie() == null) {
            suspendCancellableCoroutine<Unit> { cont -> WebSessionCookies.restore(context, stored) { if (cont.isActive) cont.resume(Unit) } }
        }
        WebSessionCookies.keepSignedIn(context)
        val signIn = setup.webLogin && WebLoginCleanup.authTokenCookie() == null
        DebugLog.log("auth", "Login's last step (web login ${setup.webLogin}, TV login ${code != null})")
        coroutineScope {
            lastStep = launch {
                var tvDone = false
                val web = if (setup.webLogin) launch { keepWebLogin(userId, stopAfterNext = { tvDone }) } else null
                _state.value = LoginUiState.LastStep(code?.verificationUri ?: TWITCH_LOGIN_URL, signIn)
                if (code != null) {
                    catching { tvLogin.await(code).getOrThrow() }
                        .orElse { e -> DebugLog.warn("auth", "TV login not kept (${DebugLog.kind(e)})") }
                    tvDone = true
                }
                web?.join()
            }
        }
        _state.value = LoginUiState.Finishing
    }

    /**
     * Looks for the twitch.tv sign-in in the web view every second and keeps it as the web login. Ends once kept, or
     * with one last look after [stopAfterNext] says so. A cookie Twitch or the account check turns down is tried
     * [COOKIE_TRIES] times (the check may just have lost the connection).
     */
    private suspend fun keepWebLogin(userId: String, stopAfterNext: () -> Boolean) {
        var tried: String? = null
        var tries = 0
        while (true) {
            val last = stopAfterNext()
            val cookie = WebLoginCleanup.authTokenCookie()
            if (cookie != tried) {
                tried = cookie
                tries = 0
            }
            if (cookie != null && tries < COOKIE_TRIES) {
                tries++
                val kept = webLogin.save(cookie, expectedUserId = userId)
                if (kept.isSuccess) {
                    DebugLog.log("auth", "twitch.tv web login kept in the last step")
                    return
                }
            }
            if (last) return
            delay(COOKIE_CHECK_MS)
        }
    }

    /** "Skip": the login is kept as it is; Settings has the rest. */
    fun skipLastStep() {
        lastStep?.cancel()
    }

    private fun fail(message: String) {
        WebLoginCleanup.clearWebView()
        _state.value = LoginUiState.Failed(message)
    }

    /** "Continue without login": watch and read chat anonymously, with channels saved on the phone. */
    fun continueAsGuest() {
        job?.cancel()
        // The cancelled login leaves nothing waiting: back from guest mode, the screen starts over (it would
        // otherwise keep the spinner of a login that was just starting).
        if (_state.value != LoginUiState.MissingClientId) _state.value = LoginUiState.Idle
        viewModelScope.launch {
            pending.clear()
            WebLoginCleanup.clearWebView()
            cleanup.beforeGuest()
            session.continueAsGuest()
        }
    }

    fun cancel() {
        job?.cancel()
        _state.value = LoginUiState.Idle
        WebLoginCleanup.clearWebView()
        viewModelScope.launch { pending.clear() }
    }

    private companion object {
        const val TWITCH_LOGIN_URL = "https://www.twitch.tv/login"
        const val COOKIE_CHECK_MS = 1_000L
        const val COOKIE_TRIES = 3
    }
}
