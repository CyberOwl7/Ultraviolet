package app.ultraviolet.ui.channelpage

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.ultraviolet.R
import app.ultraviolet.background.screenScope
import app.ultraviolet.chat.ChatDisplaySettings
import app.ultraviolet.debug.DebugLog
import app.ultraviolet.session.IntegrityTokenStore
import app.ultraviolet.session.WebLoginStore
import app.ultraviolet.ui.weblogin.WebLoginCleanup
import app.ultraviolet.websession.WebSessionCookies
import app.ultraviolet.websession.WebSessionPages
import app.ultraviolet.websession.WebSessionPurpose
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import javax.inject.Inject

@HiltViewModel
class WebSessionPageViewModel @Inject constructor(
    private val webLogin: WebLoginStore,
    private val pages: WebSessionPages,
    display: ChatDisplaySettings,
    private val integrity: IntegrityTokenStore,
) : ViewModel(screenScope()) {
    val account: StateFlow<String?> = webLogin.login
    val pressBonus: StateFlow<Boolean> =
        display.prefs.map { it.autoClaim && it.claimOnPage }.stateIn(viewModelScope, SharingStarted.Eagerly, false)
    fun token(): String? = webLogin.token
    fun closed(purpose: WebSessionPurpose, channelId: String) = pages.pageClosed(purpose, channelId)
    fun gqlRequest(path: String?, headers: Map<String, String>, userAgent: String?) = integrity.pageRequest(path, headers, userAgent)
}

/** A channel page opened with the user's twitch.tv session for one [purpose]. */
class SignedInPage(
    val purpose: WebSessionPurpose,
    accountState: State<String?>,
    pressBonusState: State<Boolean>,
    /** The page sent a request to gql.twitch.tv (WebView thread): for the opt-in integrity token test. */
    val onGqlRequest: (path: String?, headers: Map<String, String>, userAgent: String?) -> Unit,
) {
    /** Points page with the accessibility option on: the bonus button is pressed for the user. */
    val pressBonus by pressBonusState
    /** The cookie is in (or couldn't be): the page may load. */
    var ready by mutableStateOf(false)
    /** No usable twitch.tv login: the page shows logged out. */
    var failed by mutableStateOf(false)
    /** The twitch.tv account the session belongs to. */
    val account by accountState
}

/**
 * For a route with a web session purpose: puts the twitch.tv session in when the page opens and wipes everything
 * when it closes, then lets the app re-check what the user may have done there (WebSessionPages). Null for an
 * ordinary, logged-out channel page.
 */
@Composable
fun rememberSignedInPage(route: ChannelPageRoute): SignedInPage? {
    val purpose = WebSessionPurpose.of(route.webSession)
    val channelId = route.channelId
    if (purpose == null || channelId.isNullOrBlank()) return null
    val vm: WebSessionPageViewModel = hiltViewModel()
    val account = vm.account.collectAsStateWithLifecycle()
    val context = LocalContext.current.applicationContext
    val pressBonus = vm.pressBonus.collectAsStateWithLifecycle()
    val page = remember { SignedInPage(purpose, account, pressBonus, vm::gqlRequest) }
    DisposableEffect(Unit) {
        val token = vm.token()
        if (token == null) {
            WebLoginCleanup.clearWebView()
            page.failed = true
            page.ready = true
        } else {
            WebSessionCookies.restore(context, token) { ok ->
                if (!ok) DebugLog.warn("websession", "Couldn't put the twitch.tv session into the page")
                page.failed = !ok
                page.ready = true
            }
        }
        DebugLog.log("websession", "Signed-in Twitch page opened ($purpose)")
        onDispose {
            WebSessionCookies.wipe(context)
            DebugLog.log("websession", "Signed-in Twitch page closed ($purpose); session wiped")
            vm.closed(purpose, channelId)
        }
    }
    return page
}

/** What this signed-in page is for, and what happens to the session. */
@Composable
fun SignedInPageNote(page: SignedInPage) {
    val text = when {
        page.failed -> stringResource(R.string.websession_page_no_login)
        else -> {
            val who = page.account ?: "twitch.tv"
            when (page.purpose) {
                WebSessionPurpose.Follow -> stringResource(R.string.websession_page_follow, who)
                WebSessionPurpose.Unfollow -> stringResource(R.string.websession_page_unfollow, who)
                WebSessionPurpose.Points -> stringResource(R.string.websession_page_points, who)
                WebSessionPurpose.Subscribe -> stringResource(R.string.websession_page_subscribe, who)
                WebSessionPurpose.GiftSubs -> stringResource(R.string.websession_page_gift, who)
                WebSessionPurpose.BuyBits -> stringResource(R.string.websession_page_bits, who)
                WebSessionPurpose.Activate -> stringResource(R.string.websession_page_activate, who)
            }
        }
    }
    Surface(color = MaterialTheme.colorScheme.secondaryContainer, modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.Top) {
            Icon(Icons.Default.Lock, null, Modifier.padding(top = 1.dp).size(18.dp))
            Text(
                text + if (page.failed) "" else "\n" + stringResource(R.string.websession_page_privacy),
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(start = 8.dp),
            )
        }
    }
}

/** The page is on [host], not on Twitch: says so in place of the address bar a browser would have. */
@Composable
fun SitePageNote(host: String) {
    Surface(color = MaterialTheme.colorScheme.tertiaryContainer, modifier = Modifier.fillMaxWidth()) {
        Text(
            stringResource(R.string.websession_page_elsewhere, host),
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
        )
    }
}
