package app.ultraviolet.ui.login

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.ultraviolet.R
import kotlinx.serialization.Serializable

/** Log in again while still logged in (to grant permissions a newer version needs); the old login stays until then. */
@Serializable data object ReloginRoute

@Composable
fun ReloginScreen(onDone: () -> Unit, vm: LoginViewModel = hiltViewModel()) {
    val state by vm.state.collectAsStateWithLifecycle()
    LaunchedEffect(state) { if (state == LoginUiState.Done) onDone() }
    Surface(Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxSize()) {
            LoginFlow(vm, allowGuest = false)
            if (state !is LoginUiState.WaitingForApproval && state !is LoginUiState.LastStep) {
                IconButton(onClick = onDone, modifier = Modifier.safeDrawingPadding()) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.back))
                }
            }
        }
    }
}
