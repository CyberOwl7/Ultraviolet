package app.ultraviolet.ui.chat

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.ultraviolet.ui.channel.ChannelViewModel
import app.ultraviolet.ui.nav.LocalAppActions
import app.ultraviolet.websession.WebSessionPurpose

/**
 * Opens the channel's chat on twitch.tv, signed in with the twitch.tv session for that page only, so the user can
 * claim a channel points bonus with Twitch's own button when the app's automatic claim was refused. Null until the
 * channel is known. Nothing is clicked for the user, unless the accessibility option "Claim on Twitch's page for me"
 * is on (then the page presses the bonus button, [app.ultraviolet.live.BonusClickScript]).
 */
@Composable
fun rememberClaimOnPage(vm: ChannelViewModel): (() -> Unit)? {
    val state by vm.state.collectAsStateWithLifecycle()
    val user = state.user ?: return null
    val actions = LocalAppActions.current
    return remember(user.id, actions) { { actions.openSignedInPage(user.login, user.id, WebSessionPurpose.Points) } }
}

/** Opens one of Twitch's own pages for [purpose] (checkout, Get Bits), signed in for that page only. */
@Composable
fun rememberSignedInPageFor(vm: ChannelViewModel): ((WebSessionPurpose) -> Unit)? {
    val state by vm.state.collectAsStateWithLifecycle()
    val user = state.user ?: return null
    val actions = LocalAppActions.current
    return remember(user.id, actions) { { purpose -> actions.openSignedInPage(user.login, user.id, purpose) } }
}
