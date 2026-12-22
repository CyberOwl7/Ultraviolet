package app.ultraviolet.ui.login

import android.content.ClipData
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.ultraviolet.R
import app.ultraviolet.ui.common.Browser
import kotlinx.coroutines.launch

/** The login screen shown while logged out: the login flow plus "Continue without login". */
@Composable
fun LoginScreen(vm: LoginViewModel = hiltViewModel()) {
    LoginFlow(vm, allowGuest = true)
}

/**
 * Logging in, for the login screen and for "log in again" (missing permissions). Main path: approve inside the app
 * on twitch.tv's pages; fallback: the browser with the code.
 */
@Composable
fun LoginFlow(vm: LoginViewModel, allowGuest: Boolean, modifier: Modifier = Modifier) {
    val state by vm.state.collectAsStateWithLifecycle()
    val s = state
    if (s is LoginUiState.WaitingForApproval && s.inApp) {
        InAppApproval(s, vm, modifier)
        return
    }
    if (s is LoginUiState.LastStep) {
        LastStep(s, vm, modifier)
        return
    }
    val expired by vm.expiredAccount.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()

    Column(
        modifier.fillMaxSize().safeDrawingPadding().verticalScroll(rememberScrollState()).padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Text(stringResource(R.string.app_name), style = MaterialTheme.typography.displaySmall, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(8.dp))
        Text(stringResource(R.string.login_tagline), textAlign = TextAlign.Center, style = MaterialTheme.typography.bodyLarge)
        Spacer(Modifier.height(24.dp))
        expired?.let { name ->
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
                modifier = Modifier.widthIn(max = 480.dp).padding(bottom = 16.dp),
            ) {
                Text(stringResource(R.string.nav_login_expired, name), Modifier.padding(16.dp))
            }
        }

        when (s) {
            LoginUiState.MissingClientId -> Card(Modifier.widthIn(max = 480.dp)) {
                Text(stringResource(R.string.login_missing_client_id), Modifier.padding(16.dp))
            }
            LoginUiState.Idle -> StartButtons(vm)
            LoginUiState.Starting, LoginUiState.Finishing, LoginUiState.Done -> CircularProgressIndicator()
            is LoginUiState.LastStep -> Unit // its own screen, above
            is LoginUiState.WaitingForApproval -> {
                Text(stringResource(R.string.login_enter_code))
                Spacer(Modifier.height(12.dp))
                Text(
                    s.code.userCode,
                    fontSize = 40.sp,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary,
                )
                Spacer(Modifier.height(20.dp))
                Button(onClick = {
                    // In the browser by name: a plain link would open Twitch's app if it's installed (see Browser).
                    if (!Browser.open(context, s.code.verificationUri)) {
                        Toast.makeText(context, R.string.login_no_browser, Toast.LENGTH_LONG).show()
                    }
                }) { Text(stringResource(R.string.login_open_twitch)) }
                Spacer(Modifier.height(8.dp))
                OutlinedButton(onClick = {
                    scope.launch { clipboard.setClipEntry(ClipEntry(ClipData.newPlainText("code", s.code.userCode))) }
                }) { Text(stringResource(R.string.login_copy_code)) }
                Spacer(Modifier.height(20.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.padding(end = 12.dp).size(20.dp), strokeWidth = 2.dp)
                    Text(stringResource(R.string.login_waiting))
                }
                Spacer(Modifier.height(12.dp))
                Hint(stringResource(R.string.login_come_back))
                TextButton(onClick = { vm.useBrowser(false) }) { Text(stringResource(R.string.nav_login_in_app_instead)) }
                TextButton(onClick = vm::cancel) { Text(stringResource(R.string.cancel)) }
            }
            is LoginUiState.Failed -> {
                Text(s.message, color = MaterialTheme.colorScheme.error, textAlign = TextAlign.Center)
                Spacer(Modifier.height(16.dp))
                StartButtons(vm, retry = true)
            }
        }
        if (allowGuest && s !is LoginUiState.WaitingForApproval && s != LoginUiState.Finishing && s != LoginUiState.Done) {
            Spacer(Modifier.height(24.dp))
            OutlinedButton(onClick = vm::continueAsGuest) { Text(stringResource(R.string.login_continue_as_guest)) }
            Spacer(Modifier.height(4.dp))
            Hint(stringResource(R.string.login_guest_explained))
        }
    }
}

/** "Log in with Twitch" (in the app), and the browser way as a fallback. */
@Composable
private fun StartButtons(vm: LoginViewModel, retry: Boolean = false) {
    Button(onClick = { vm.expiredNoticeShown(); vm.start(inApp = true) }) {
        Text(stringResource(if (retry) R.string.try_again else R.string.login_button))
    }
    Spacer(Modifier.height(4.dp))
    Hint(stringResource(R.string.nav_login_in_app_explained))
    Spacer(Modifier.height(24.dp))
    OutlinedButton(onClick = { vm.expiredNoticeShown(); vm.start(inApp = false) }) { Text(stringResource(R.string.nav_login_use_browser)) }
    Spacer(Modifier.height(4.dp))
    Hint(stringResource(R.string.nav_login_browser_note))
}

/**
 * twitch.tv inside the app: sign in, tap Authorize. That one sign-in also becomes the twitch.tv web login (subs,
 * Bits, Turbo; see LoginViewModel), which the line above the page says.
 */
@Composable
private fun InAppApproval(s: LoginUiState.WaitingForApproval, vm: LoginViewModel, modifier: Modifier) {
    var blockedSignIn by remember { mutableStateOf(false) }
    Surface(modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().safeDrawingPadding()) {
            Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                Text(stringResource(R.string.nav_login_in_app_title), style = MaterialTheme.typography.titleMedium)
                Text(
                    stringResource(if (blockedSignIn) R.string.nav_login_no_google else R.string.nav_login_in_app_steps),
                    style = MaterialTheme.typography.bodySmall,
                    color = if (blockedSignIn) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    stringResource(R.string.nav_login_one_login),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
            TwitchLoginWebView(
                url = s.code.verificationUri,
                onBlockedSignIn = { blockedSignIn = true },
                modifier = Modifier.weight(1f).fillMaxWidth(),
            )
            Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.padding(8.dp).size(20.dp), strokeWidth = 2.dp)
                Text(stringResource(R.string.login_waiting), style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                TextButton(onClick = { vm.useBrowser(true) }) { Text(stringResource(R.string.nav_login_use_browser)) }
                TextButton(onClick = vm::cancel) { Text(stringResource(R.string.cancel)) }
            }
        }
    }
}

/** The login's last step on twitch.tv: one more Authorize, after a browser login with a sign-in before it. */
@Composable
private fun LastStep(s: LoginUiState.LastStep, vm: LoginViewModel, modifier: Modifier) {
    var blockedSignIn by remember { mutableStateOf(false) }
    Surface(modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().safeDrawingPadding()) {
            Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                Text(stringResource(R.string.login_last_step_title), style = MaterialTheme.typography.titleMedium)
                Text(
                    stringResource(
                        when {
                            blockedSignIn -> R.string.login_last_step_no_google
                            s.signIn -> R.string.login_last_step_sign_in
                            else -> R.string.login_last_step_authorize
                        },
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = if (blockedSignIn) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            TwitchLoginWebView(
                url = s.url,
                onBlockedSignIn = { blockedSignIn = true },
                modifier = Modifier.weight(1f).fillMaxWidth(),
            )
            Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    stringResource(R.string.login_last_step_skip_note),
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.weight(1f).padding(8.dp),
                )
                TextButton(onClick = vm::skipLastStep) { Text(stringResource(R.string.login_last_step_skip)) }
            }
        }
    }
}

@Composable
private fun Hint(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        textAlign = TextAlign.Center,
        modifier = Modifier.widthIn(max = 420.dp),
    )
}
