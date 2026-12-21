package app.ultraviolet.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.ultraviolet.R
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
class TvLoginViewModel @Inject constructor(private val tv: TvLoginStore, web: WebLoginStore) : ViewModel() {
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
    val actions = LocalAppActions.current
    Surface(
        shape = MaterialTheme.shapes.extraLarge,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
    ) {
        Column(Modifier.padding(16.dp)) {
            Text(stringResource(R.string.tv_login_section), style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(4.dp))
            Text(stringResource(R.string.tv_login_summary), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(8.dp))
            val current = login
            when {
                current != null -> {
                    Text(stringResource(R.string.tv_login_as, current), style = MaterialTheme.typography.bodyMedium)
                    TextButton(onClick = { vm.disconnect() }, contentPadding = PaddingValues(0.dp)) { Text(stringResource(R.string.tv_login_disconnect)) }
                }
                web == null -> Text(stringResource(R.string.tv_login_needs_web), style = MaterialTheme.typography.bodySmall)
                else -> {
                    (state as? TvLoginState.Waiting)?.let { Text(stringResource(R.string.tv_login_waiting, it.code), style = MaterialTheme.typography.bodyMedium) }
                    (state as? TvLoginState.Failed)?.let { Text(stringResource(R.string.tv_login_failed, it.reason), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
                    OutlinedButton(
                        onClick = { vm.connect { code -> actions.openSignedInPage(code, "tv", WebSessionPurpose.Activate) } },
                        enabled = state !is TvLoginState.Starting,
                    ) { Text(stringResource(if (state is TvLoginState.Waiting) R.string.tv_login_reopen else R.string.tv_login_connect)) }
                }
            }
        }
    }
}
