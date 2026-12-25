package app.ultraviolet.ui.nav

import androidx.compose.runtime.staticCompositionLocalOf
import app.ultraviolet.websession.WebSessionPurpose

/**
 * Navigation the start screen, cards, channel screen and settings sections can trigger without each screen taking a
 * new callback parameter (which would touch every shared screen's signature). Provided by AppNav.
 */
data class AppActions(
    val openChannel: (login: String) -> Unit = {},
    /**
     * Another channel in place of the screen of [from]: the one a raid went to (back skips the raider, offline now), or one
     * picked in the player's stream switcher.
     */
    val followRaid: (login: String, from: String) -> Unit = { _, _ -> },
    /**
     * The channel's page in the app (ChannelProfileScreen): for an offline channel, or a channel's name or picture.
     * Live streams (cards, raids, notifications) still open the stream.
     */
    val openProfile: (login: String) -> Unit = {},
    /** A channel video or clip in the app's video player. */
    val openVideo: (route: app.ultraviolet.ui.video.VideoRoute) -> Unit = {},
    /** The best clips of the user's channels since they last watched them (CatchUpScreen). */
    val openCatchUp: () -> Unit = {},
    /** Ends the live stream (and its mini player): a video player opening. */
    val stopStream: () -> Unit = {},
    /** The channel's stream screen from its page: back to it if it's in the back stack, else a new one. */
    val watchChannel: (login: String) -> Unit = {},
    /** The channel's twitch.tv page signed in with the user's twitch.tv session, for one job (see SignedInPage). */
    val openSignedInPage: (login: String, channelId: String, purpose: WebSessionPurpose) -> Unit = { _, _, _ -> },
    val openCategory: (id: String, name: String) -> Unit = { _, _ -> },
    /** Log in again (missing permissions) without logging out first. */
    val openRelogin: () -> Unit = {},
    /** A guest logs in: back to the login screen (the stream playing ends). */
    val logIn: () -> Unit = {},
    val openDebug: () -> Unit = {},
    val openTwitchCheck: () -> Unit = {},
    /** The queues of all channels the user moderates, in one list. */
    val openModQueues: () -> Unit = {},
    val openWebLogin: () -> Unit = {},
    /** The start screen's Browse page searching live streams with this tag (from a tag on any stream). */
    val openTagSearch: (tag: String) -> Unit = {},
    /** A stream is about to be opened (its card is pressed): start finding it now (see StreamPrefetch). */
    val warmStream: (login: String) -> Unit = {},
)

val LocalAppActions = staticCompositionLocalOf { AppActions() }
