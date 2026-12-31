package app.ultraviolet.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.ultraviolet.R
import app.ultraviolet.background.screenScope
import app.ultraviolet.debug.DebugLog
import app.ultraviolet.session.TvLoginStore
import app.ultraviolet.session.WebLoginStore
import app.ultraviolet.ui.nav.LocalAppActions
import app.ultraviolet.websession.WebSessionPurpose
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

/** What connecting the TV login is doing. */
sealed interface TvLoginState {
    data object Idle : TvLoginState
    data object Starting : TvLoginState
    /** Waiting for Authorize on Twitch's activation page ([code]). */
    data class Waiting(val code: String) : TvLoginState
    data class Failed(val reason: String) : TvLoginState
}

@HiltViewModel
class TvLoginViewModel @Inject constructor(private val tv: TvLoginStore, web: WebLoginStore) : ViewModel(screenScope()) {
    val login: StateFlow<String?> = tv.login
    val webLogin: StateFlow<String?> = web.login
    private val _state = MutableStateFlow<TvLoginState>(TvLoginState.Idle)
    val state: StateFlow<TvLoginState> = _state.asStateFlow()
    private var job: Job? = null

    /** Starts the flow; [open] gets the code to show Twitch's activation page for. */
    fun connect(open: (String) -> Unit) {
        job?.cancel()
        _state.value = TvLoginState.Starting
        job = viewModelScope.launch {
            try {
                val code = tv.start()
                _state.value = TvLoginState.Waiting(code.userCode)
                open(code.userCode)
                tv.await(code)
                    .onSuccess { _state.value = TvLoginState.Idle }
                    .onFailure { _state.value = TvLoginState.Failed(it.message ?: "") }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                DebugLog.warn("auth", "TV login failed (${e.javaClass.simpleName})")
                _state.value = TvLoginState.Failed(e.message ?: e.javaClass.simpleName)
            }
        }
    }

    fun disconnect() = viewModelScope.launch { tv.clear() }
}

/**
 * Settings, under the twitch.tv login: the optional Android TV login, which lets follows, bonus claims, redeems,
 * cheers and drop claims skip Twitch's integrity check (and its page) when Twitch accepts it.
 */
@Composable
internal fun TvLoginSection(vm: TvLoginViewModel = hiltViewModel()) {
    val login by vm.login.collectAsStateWithLifecycle()
    val web by vm.webLogin.collectAsStateWithLifecycle()
    val state by vm.state.collectAsStateWithLifecycle()
    if (login == null && web == null) return // it goes with a twitch.tv login: nothing to do here before that one
    val actions = LocalAppActions.current
    val current = login
    Column {
        HorizontalDivider(Modifier.padding(horizontal = 16.dp), color = MaterialTheme.colorScheme.outlineVariant)
        Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            SettingText(
                stringResource(R.string.tv_login_section),
                if (current != null) stringResource(R.string.tv_login_as, current) else stringResource(R.string.tv_login_summary),
                Modifier.weight(1f),
            )
            if (current != null) {
                TextButton(onClick = { vm.disconnect() }) { Text(stringResource(R.string.tv_login_disconnect)) }
            } else {
                TextButton(
                    onClick = { vm.connect { code -> actions.openSignedInPage(code, "tv", WebSessionPurpose.Activate) } },
                    enabled = state !is TvLoginState.Starting,
                ) { Text(stringResource(if (state is TvLoginState.Waiting) R.string.tv_login_reopen else R.string.tv_login_connect)) }
            }
        }
        if (current == null) {
            (state as? TvLoginState.Waiting)?.let { Hint(stringResource(R.string.tv_login_waiting, it.code)) }
            (state as? TvLoginState.Failed)?.let { Hint(stringResource(R.string.tv_login_failed, it.reason), error = true) }
        }
    }
}
