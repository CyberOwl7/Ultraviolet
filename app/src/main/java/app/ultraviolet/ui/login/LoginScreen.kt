package app.ultraviolet.ui.login

import android.widget.Toast
import androidx.annotation.StringRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.painterResource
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
import app.ultraviolet.ui.common.UnofficialLine
import app.ultraviolet.ui.common.UnofficialNotice
import app.ultraviolet.ui.common.rememberCopy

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
    val copy = rememberCopy()

    Column(
        modifier.fillMaxSize().safeDrawingPadding().verticalScroll(rememberScrollState()).padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Logo()
        Text(stringResource(R.string.app_name), style = MaterialTheme.typography.displaySmall, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 20.dp))
        Text(
            stringResource(R.string.login_tagline),
            textAlign = TextAlign.Center,
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 4.dp, bottom = 20.dp),
        )
        UnofficialNotice(WIDE.padding(bottom = 24.dp))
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
            LoginUiState.Idle -> StartButtons(vm, allowGuest)
            LoginUiState.Starting, LoginUiState.Finishing, LoginUiState.Done -> CircularProgressIndicator()
            is LoginUiState.LastStep -> Unit // its own screen, above
            is LoginUiState.WaitingForApproval -> {
                Surface(shape = MaterialTheme.shapes.extraLarge, color = MaterialTheme.colorScheme.surfaceContainerHigh, modifier = WIDE) {
                    Column(Modifier.padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(stringResource(R.string.login_enter_code), textAlign = TextAlign.Center)
                        Text(
                            s.code.userCode,
                            fontSize = 40.sp,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.padding(top = 12.dp),
                        )
                    }
                }
                Spacer(Modifier.height(16.dp))
                Button(
                    onClick = {
                        // In the browser by name: a plain link would open Twitch's app if it's installed (see Browser).
                        if (!Browser.open(context, s.code.verificationUri)) {
                            Toast.makeText(context, R.string.login_no_browser, Toast.LENGTH_LONG).show()
                        }
                    },
                    modifier = WIDE,
                ) { Text(stringResource(R.string.login_open_twitch)) }
                OutlinedButton(onClick = { copy("code", s.code.userCode) }, modifier = WIDE) { Text(stringResource(R.string.login_copy_code)) }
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
                StartButtons(vm, allowGuest, retry = true)
            }
        }
        // (Beside the login's buttons where those show: StartButtons.)
        if (allowGuest && (s == LoginUiState.MissingClientId || s == LoginUiState.Starting)) {
            Spacer(Modifier.height(24.dp))
            GuestButton(vm)
        }
    }
}

/** The app's icon, as the launcher shows it. */
@Composable
private fun Logo() {
    Box(Modifier.size(LOGO).clip(RoundedCornerShape(28.dp)).background(colorResource(R.color.ic_launcher_background)), contentAlignment = Alignment.Center) {
        // An adaptive icon's layer is 1.5 times as large as what shows of it.
        Image(painterResource(R.drawable.ic_launcher_foreground), null, Modifier.requiredSize(LOGO * 1.5f))
    }
}

private val LOGO = 96.dp

/** The buttons, one under the other, all as wide. */
private val WIDE = Modifier.widthIn(max = 420.dp).fillMaxWidth()

/** The accounts logged in here already, "Log in with Twitch" (in the app), going on as a guest ([allowGuest]), and last the browser way as a fallback. */
@Composable
private fun StartButtons(vm: LoginViewModel, allowGuest: Boolean, retry: Boolean = false) {
    if (allowGuest) app.ultraviolet.ui.accounts.SavedAccounts(WIDE)
    Button(onClick = { vm.start(inApp = true) }, modifier = WIDE.heightIn(min = 52.dp)) {
        Text(stringResource(if (retry) R.string.try_again else R.string.login_button), style = MaterialTheme.typography.titleMedium)
    }
    Spacer(Modifier.height(6.dp))
    Hint(stringResource(R.string.nav_login_in_app_explained))
    Spacer(Modifier.height(6.dp))
    Hint(stringResource(R.string.login_password_manager))
    if (allowGuest) {
        Spacer(Modifier.height(20.dp))
        GuestButton(vm)
    }
    Spacer(Modifier.height(20.dp))
    TextButton(onClick = { vm.start(inApp = false) }) { Text(stringResource(R.string.nav_login_use_browser)) }
    Hint(stringResource(R.string.nav_login_browser_note))
}

@Composable
private fun GuestButton(vm: LoginViewModel) {
    OutlinedButton(onClick = vm::continueAsGuest, modifier = WIDE.heightIn(min = 52.dp)) { Text(stringResource(R.string.login_continue_as_guest)) }
    Spacer(Modifier.height(6.dp))
    Hint(stringResource(R.string.login_guest_explained))
}

/**
 * twitch.tv inside the app: sign in, tap Authorize. That one sign-in also becomes the twitch.tv web login (subs,
 * Bits, Turbo; see LoginViewModel), which the line above the page says.
 */
@Composable
private fun InAppApproval(s: LoginUiState.WaitingForApproval, vm: LoginViewModel, modifier: Modifier) =
    TwitchPage(
        url = s.code.verificationUri,
        title = R.string.nav_login_in_app_title,
        steps = R.string.nav_login_in_app_steps,
        noGoogle = R.string.nav_login_no_google,
        modifier = modifier,
        note = R.string.nav_login_one_login,
    ) {
        // Onto more lines where they don't fit in one (a small phone, a language with longer words).
        FlowRow(Modifier.weight(1f), horizontalArrangement = Arrangement.End, itemVerticalAlignment = Alignment.CenterVertically) {
            CircularProgressIndicator(Modifier.padding(8.dp).size(20.dp), strokeWidth = 2.dp)
            Text(stringResource(R.string.login_waiting), style = MaterialTheme.typography.bodySmall)
            TextButton(onClick = { vm.useBrowser(true) }) { Text(stringResource(R.string.nav_login_use_browser)) }
            TextButton(onClick = vm::cancel) { Text(stringResource(R.string.cancel)) }
        }
    }

/** The login's last step on twitch.tv: one more Authorize, after a browser login with a sign-in before it. */
@Composable
private fun LastStep(s: LoginUiState.LastStep, vm: LoginViewModel, modifier: Modifier) =
    TwitchPage(
        url = s.url,
        title = R.string.login_last_step_title,
        steps = if (s.signIn) R.string.login_last_step_sign_in else R.string.login_last_step_authorize,
        noGoogle = R.string.login_last_step_no_google,
        modifier = modifier,
    ) {
        Text(
            stringResource(R.string.login_last_step_skip_note),
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.weight(1f).padding(8.dp),
        )
        TextButton(onClick = vm::skipLastStep) { Text(stringResource(R.string.login_last_step_skip)) }
    }

/**
 * twitch.tv at [url] under a [title] and what to do there: [steps], or [noGoogle] once a sign-in was tapped that refuses
 * web views; [note] below that, [buttons] below the page.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TwitchPage(
    url: String,
    @StringRes title: Int,
    @StringRes steps: Int,
    @StringRes noGoogle: Int,
    modifier: Modifier,
    @StringRes note: Int? = null,
    buttons: @Composable RowScope.() -> Unit,
) {
    var blockedSignIn by remember { mutableStateOf(false) }
    Surface(modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().safeDrawingPadding()) {
            Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                Text(stringResource(title), style = MaterialTheme.typography.titleMedium)
                UnofficialLine(Modifier.padding(vertical = 4.dp))
                Text(
                    stringResource(if (blockedSignIn) noGoogle else steps),
                    style = MaterialTheme.typography.bodySmall,
                    color = if (blockedSignIn) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (note != null && !WindowInsets.isImeVisible) { // the page needs the room while typing
                    Text(
                        stringResource(note),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                }
            }
            TwitchLoginWebView(url, onBlockedSignIn = { blockedSignIn = true }, modifier = Modifier.weight(1f).fillMaxWidth())
            Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically, content = buttons)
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
