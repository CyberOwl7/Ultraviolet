package app.ultraviolet.ui.login

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import android.content.Context
import app.ultraviolet.BuildConfig
import app.ultraviolet.debug.DebugLog
import app.ultraviolet.twitch.catching
import app.ultraviolet.twitch.orElse
import app.ultraviolet.ui.common.NetworkDiagnostics
import dagger.hilt.android.qualifiers.ApplicationContext
import app.ultraviolet.session.Account
import app.ultraviolet.session.PendingLoginStore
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
 * In-app, the user can opt in to keeping twitch.tv's own login cookie as the web login (WebLoginStore: ad-free
 * subs/Turbo, follows, sent only to gql.twitch.tv). Afterwards the web view's cookies and storage are wiped.
 */
@HiltViewModel
class LoginViewModel @Inject constructor(
    private val auth: DeviceCodeAuth,
    private val session: SessionStore,
    private val pending: PendingLoginStore,
    private val webLogin: WebLoginStore,
    private val http: OkHttpClient,
    @ApplicationContext private val context: Context,
) : ViewModel() {
    private val _state = MutableStateFlow(
        if (BuildConfig.TWITCH_CLIENT_ID.isBlank()) LoginUiState.MissingClientId else LoginUiState.Idle,
    )
    val state: StateFlow<LoginUiState> = _state.asStateFlow()

    private val _captureWebLogin = MutableStateFlow(false)
    /** Opt-in: also keep the twitch.tv login for ad-free playback and follows. Off unless ticked. */
    val captureWebLogin: StateFlow<Boolean> = _captureWebLogin.asStateFlow()
    fun setCaptureWebLogin(on: Boolean) { _captureWebLogin.value = on }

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
            DebugLog.log("auth", "Login result: ${result.javaClass.simpleName}")
            when (result) {
                DeviceCodeResult.Denied -> fail("Login was declined on Twitch.")
                DeviceCodeResult.Expired -> fail("The code expired. Try again.")
                is DeviceCodeResult.Success -> {
                    // Read the twitch.tv cookie before the screen (and its web view) goes away.
                    val cookie = if (_captureWebLogin.value) WebLoginCleanup.authTokenCookie() else null
                    _state.value = LoginUiState.Finishing
                    val token = result.tokens.accessToken
                    // The session isn't stored yet, so look the user up with this token directly.
                    val helix = HelixClient(http, BuildConfig.TWITCH_CLIENT_ID, object : TokenProvider {
                        override suspend fun accessToken() = token
                        override suspend fun refreshAfterRejection(rejected: String): String? = null
                    })
                    val user = helix.getUsers().first()
                    if (cookie != null) {
                        webLogin.save(cookie)
                            .onSuccess { DebugLog.log("auth", "twitch.tv web login kept") }
                            .onFailure { DebugLog.warn("auth", "twitch.tv web login not kept: ${it.message}") }
                    } else if (_captureWebLogin.value) {
                        DebugLog.warn("auth", "twitch.tv web login wanted, but no cookie found")
                    }
                    WebLoginCleanup.clearWebView()
                    session.signIn(result.tokens, Account(user.id, user.login, user.displayName, user.profileImageUrl))
                    _state.value = LoginUiState.Done
                }
            }
        }.orElse { e ->
            pending.clear()
            DebugLog.error("auth", "Login failed", e)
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
