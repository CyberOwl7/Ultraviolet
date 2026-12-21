package app.ultraviolet.ui.login

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import android.content.Context
import app.ultraviolet.BuildConfig
import app.ultraviolet.debug.DebugLog
import app.ultraviolet.twitch.TwitchApiException
import app.ultraviolet.twitch.catching
import app.ultraviolet.twitch.orElse
import app.ultraviolet.ui.common.NetworkDiagnostics
import dagger.hilt.android.qualifiers.ApplicationContext
import app.ultraviolet.session.Account
import app.ultraviolet.session.AccountCleanup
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
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import javax.inject.Inject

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
 * the code. Afterwards the web view's cookies and storage are wiped. Approved in the browser, the app can't see that
 * sign-in: the web login is then left as it was (Settings offers the one extra sign-in).
 */
@HiltViewModel
class LoginViewModel @Inject constructor(
    private val auth: DeviceCodeAuth,
    private val session: SessionStore,
    private val pending: PendingLoginStore,
    private val webLogin: WebLoginStore,
    private val cleanup: AccountCleanup,
    private val http: OkHttpClient,
    @ApplicationContext private val context: Context,
) : ViewModel() {
    private val _state = MutableStateFlow(
        if (BuildConfig.TWITCH_CLIENT_ID.isBlank()) LoginUiState.MissingClientId else LoginUiState.Idle,
    )
    val state: StateFlow<LoginUiState> = _state.asStateFlow()

    /** Name of an account whose login expired or was revoked (the login screen explains). */
    val expiredAccount: StateFlow<String?> = session.expiredAccount
    fun expiredNoticeShown() = session.expiredNoticeShown()

    private var job: Job? = null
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

    /** [inApp]: approve inside the app (default); false: in the browser with the code. */
    fun start(inApp: Boolean = true) {
        if (_state.value == LoginUiState.MissingClientId) return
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
            // Spelled out: a class name reads as a letter in a release build (names are shortened there).
            val outcome = when (result) {
                is DeviceCodeResult.Success -> "approved"
                DeviceCodeResult.Denied -> "denied"
                DeviceCodeResult.Expired -> "expired"
            }
            DebugLog.log("auth", "Login result: $outcome")
            when (result) {
                DeviceCodeResult.Denied -> fail("Login was declined on Twitch.")
                DeviceCodeResult.Expired -> fail("The code expired. Try again.")
                is DeviceCodeResult.Success -> {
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
                    WebLoginCleanup.clearWebView()
                    session.signIn(result.tokens, Account(user.id, user.login, user.displayName, user.profileImageUrl))
                    _state.value = LoginUiState.Done
                }
            }
        }.orElse { e ->
            pending.clear()
            // The status or the kind of failure only: an exception's text can quote Twitch's answer.
            DebugLog.error("auth", "Login failed (${if (e is TwitchApiException) "HTTP ${e.status}" else e.javaClass.simpleName})")
            fail(NetworkDiagnostics.explain(context, e))
        }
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
            session.continueAsGuest()
        }
    }

    fun cancel() {
        job?.cancel()
        _state.value = LoginUiState.Idle
        WebLoginCleanup.clearWebView()
        viewModelScope.launch { pending.clear() }
    }
}
