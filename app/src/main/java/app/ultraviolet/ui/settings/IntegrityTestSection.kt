package app.ultraviolet.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.ultraviolet.R
import app.ultraviolet.background.screenScope
import app.ultraviolet.session.IntegrityTokenStore
import app.ultraviolet.settings.AppDateTime
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class IntegrityTestViewModel @Inject constructor(private val store: IntegrityTokenStore) : ViewModel(screenScope()) {
    val enabled = store.enabled
    val copied = store.copied
    fun setEnabled(on: Boolean) = viewModelScope.launch { store.setEnabled(on) }
    fun forget() = viewModelScope.launch { store.forget() }
}

/** Settings (root, under the twitch.tv login): the opt-in integrity token test, off by default. */
@Composable
internal fun IntegrityTestSection(vm: IntegrityTestViewModel = hiltViewModel()) {
    val enabled by vm.enabled.collectAsStateWithLifecycle()
    val copied by vm.copied.collectAsStateWithLifecycle()
    Column {
        SwitchRow(stringResource(R.string.integrity_test), stringResource(R.string.integrity_test_summary), enabled, vm::setEnabled)
        if (enabled) IntegrityStatus(copied, vm::forget)
    }
}

@Composable
private fun IntegrityStatus(copied: IntegrityTokenStore.Copied?, onForget: () -> Unit) {
    Column(Modifier.padding(horizontal = 16.dp)) {
        val c = copied
        val context = LocalContext.current
        fun time(ms: Long) = AppDateTime.time(context, ms)
        val status = when {
            c == null -> stringResource(R.string.integrity_test_none)
            c.token.expiresAt == null -> stringResource(R.string.integrity_test_copied, time(c.copiedAt))
            !c.token.usable() -> stringResource(R.string.integrity_test_expired, time(c.token.expiresAt!!))
            else -> stringResource(R.string.integrity_test_valid, time(c.copiedAt), time(c.token.expiresAt!!))
        }
        Text(status, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (c != null) {
            TextButton(onClick = onForget, contentPadding = PaddingValues(0.dp)) { Text(stringResource(R.string.integrity_test_forget)) }
        }
    }
}
