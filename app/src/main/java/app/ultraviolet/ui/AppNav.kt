package app.ultraviolet.ui

import android.content.Intent
import android.os.Handler
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivity
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.width
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import android.annotation.SuppressLint
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.animation.core.tween
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.graphicsLayer
import androidx.lifecycle.compose.LifecycleEventEffect
import app.ultraviolet.settings.pipAllowed
import app.ultraviolet.ui.player.AwayBehaviour
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.LocalView
import androidx.core.util.Consumer
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.navigation.NavHostController
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.compose.NavHost
import app.ultraviolet.ui.nav.cardScreen
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navDeepLink
import app.ultraviolet.playback.PlayingChannel
import app.ultraviolet.playback.rememberPlayer
import app.ultraviolet.session.SessionState
import app.ultraviolet.session.SessionStore
import app.ultraviolet.ui.channel.ChannelScreen
import app.ultraviolet.ui.channel.rememberPlayerUiState
import app.ultraviolet.ui.common.ChatLinks
import app.ultraviolet.ui.common.LocalPip
import app.ultraviolet.ui.common.Motion
import app.ultraviolet.ui.home.TagSearchRequests
import app.ultraviolet.ui.nav.NavMotion
import app.ultraviolet.ui.common.rememberIsInPip
import app.ultraviolet.ui.channelpage.ChannelPageRoute
import app.ultraviolet.ui.channelpage.ChannelPageScreen
import app.ultraviolet.ui.profile.ChannelProfileRoute
import app.ultraviolet.ui.profile.ChannelProfileScreen
import app.ultraviolet.ui.video.VideoPlayerScreen
import app.ultraviolet.ui.video.VideoRoute
import app.ultraviolet.ui.check.TwitchCheckRoute
import app.ultraviolet.ui.check.TwitchCheckScreen
import app.ultraviolet.ui.debug.DebugRoute
import app.ultraviolet.ui.debug.DebugScreen
import app.ultraviolet.ui.home.CategoryRoute
import app.ultraviolet.ui.home.CategoryScreen
import app.ultraviolet.ui.home.HomeScreen
import app.ultraviolet.ui.login.ReloginRoute
import app.ultraviolet.ui.login.ReloginScreen
import app.ultraviolet.ui.mod.ModChannelRoute
import app.ultraviolet.ui.nav.AppActions
import app.ultraviolet.ui.nav.LocalAppActions
import androidx.navigation.toRoute
import app.ultraviolet.ui.login.LoginScreen
import app.ultraviolet.ui.multi.MultiViewScreen
import app.ultraviolet.ui.mod.ModerationRoute
import app.ultraviolet.ui.mod.moderationGraph
import app.ultraviolet.ui.player.LocalPlayer
import app.ultraviolet.ui.player.MiniPlayer
import app.ultraviolet.ui.player.MiniDock
import app.ultraviolet.ui.player.VideoStill
import app.ultraviolet.ui.player.LocalMiniDock
import app.ultraviolet.ui.player.PlayerHostViewModel
import app.ultraviolet.ui.stream.StreamManagerRoute
import app.ultraviolet.ui.stream.streamManagerGraph
import app.ultraviolet.ui.settings.SettingsScreen
import app.ultraviolet.ui.weblogin.WebLoginScreen
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable

@Serializable data object FollowingRoute
@Serializable data class ChannelRoute(val login: String)
@Serializable data object SettingsRoute
@Serializable data object WebLoginRoute
@Serializable data object MultiViewRoute
@Serializable data object CatchUpRoute

@Composable
fun AppNav(session: SessionStore) {
    val state by session.state.collectAsStateWithLifecycle()
    // Logged in, with the login's last step still on the login screen (LoginViewModel.finishSetup).
    val finishing by session.finishingLogin.collectAsStateWithLifecycle()
    // Links in text (chat messages) open through here: a Twitch channel in the app, other pages in the browser or the
    // app that handles them (ChatLinks).
    val context = LocalContext.current
    val links = remember(context) { ChatLinks.Handler(context) }
    val scope = rememberCoroutineScope() // outlives MainNav, which goes when the guest session ends
    CompositionLocalProvider(LocalUriHandler provides links) {
        Surface(Modifier.fillMaxSize()) {
            when {
                state == SessionState.Loading -> StartingUp()
                state == SessionState.LoggedOut || finishing -> LoginScreen()
                else -> MainNav(guest = state == SessionState.Guest, logIn = { scope.launch { session.leaveGuest() } })
            }
        }
    }
}

/** Until the login is read. That is a moment, so a spinner only comes up when it takes longer: else it just flickered. */
@Composable
private fun StartingUp() {
    val shown = remember { Animatable(0f) }
    LaunchedEffect(shown) { shown.animateTo(1f, Motion.enter(delay = 300)) }
    Box(Modifier.fillMaxSize().graphicsLayer { alpha = shown.value }, contentAlignment = Alignment.Center) { CircularProgressIndicator() }
}

/** The app once logged in (or as a guest): screens, plus the one player and its mini window / PiP. */
@Composable
private fun MainNav(guest: Boolean, logIn: () -> Unit) {
    val nav = rememberNavController()
    val player = rememberPlayer()
    val host: PlayerHostViewModel = hiltViewModel()
    val playing by host.channel.collectAsStateWithLifecycle()
    val choices by host.choices.collectAsStateWithLifecycle()
    val activity = LocalActivity.current as? ComponentActivity
    val pip = LocalPip.current

    // A twitch.tv link or notification tapped while the app is already open. Such intents carry NEW_TASK (always for
    // the singleTask activity, and from notifications), on which handleDeepLink finishes the activity and starts it
    // again on a fresh stack: the stream playing would end. Without it, the screen opens on top of what's there.
    DisposableEffect(activity, nav) {
        val listener = Consumer<Intent> { intent ->
            // A channel opens on top of the page shown: handleDeepLink would take the open pages of another part
            // (Settings) away. By its link, which the chat reads "lurk" from (ChannelChatViewModel.startLurking).
            val link = intent.data?.takeIf { it.host in TWITCH_HOSTS && it.pathSegments.size == 1 && nav.graph.hasDeepLink(it) }
            val top = nav.currentBackStackEntry?.takeIf { it.destination.hasRoute<ChannelRoute>() }?.toRoute<ChannelRoute>()?.login
            if (link != null && !(link.query == null && top.equals(link.lastPathSegment, ignoreCase = true))) nav.navigate(link)
            else if (link == null) nav.handleDeepLink(Intent(intent).setFlags(intent.flags and Intent.FLAG_ACTIVITY_NEW_TASK.inv()))
        }
        activity?.addOnNewIntentListener(listener)
        onDispose { activity?.removeOnNewIntentListener(listener) }
    }
    // Logging out or leaving the app for good (not just rotating) ends the stream; leaving it for a moment doesn't.
    DisposableEffect(Unit) {
        onDispose {
            if (activity?.isChangingConfigurations != true) {
                host.close()
                host.channelScreens.clear()
                host.screens.viewModelStore.clear() // or the old account's screens go on loading, a stream manager's sockets stay up
            }
        }
    }

    val ui = rememberPlayerUiState(player)
    val streamActive = playing != null
    // PiP whenever a stream plays, on the channel screen or in the mini player, but not while lurking (nobody's
    // watching then: leaving the app keeps it playing without a window). The screen stays on meanwhile (not while
    // lurking either).
    val uiPrefs by host.uiPrefs.collectAsStateWithLifecycle()
    val pipAllowed = uiPrefs.pipAllowed(choices.lurking, choices.lurkSound)
    DisposableEffect(ui.playing, streamActive, pipAllowed) {
        pip?.setEnabled(ui.playing && streamActive && pipAllowed)
        onDispose { pip?.setEnabled(false) }
    }
    val view = LocalView.current
    DisposableEffect(ui.playing, choices.lurking) {
        view.keepScreenOn = ui.playing && !choices.lurking
        onDispose { view.keepScreenOn = false }
    }
    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onVideoSizeChanged(videoSize: VideoSize) {
                pip?.setVideoSize(videoSize.width, videoSize.height)
            }
        }
        player?.addListener(listener)
        onDispose { player?.removeListener(listener) }
    }
    val entry by nav.currentBackStackEntryAsState()
    val onChannelScreen = entry?.destination?.hasRoute<ChannelRoute>() == true
    // Leaving the app goes into PiP by itself per screen (Settings › Picture-in-picture & background).
    // The video player counts as a player screen.
    val onVideoScreen = entry?.destination?.hasRoute<VideoRoute>() == true
    SideEffect { pip?.setAutoEnter(if (onChannelScreen || onVideoScreen) uiPrefs.pipLeavingPlayer else uiPrefs.pipLeavingMini) }
    val latestPlaying by rememberUpdatedState(playing)
    val latestOnChannel by rememberUpdatedState(onChannelScreen)
    // The PiP window closed (the app is stopped then) and paused the stream: play it again, at live, as soon as
    // the app is back, instead of showing a frozen picture from minutes ago.
    // Settings › Picture-in-picture & background: what the stream does while the app is out of sight (AwayBehaviour).
    val away = remember(host) { AwayBehaviour(host) }
    SideEffect { away.player = player }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { away.onBack() }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) {
        val a = activity
        if (a != null && !a.isChangingConfigurations && !a.isInPictureInPictureMode) {
            val power = a.getSystemService(android.os.PowerManager::class.java)
            val screenOff = power?.isInteractive == false
            // A moment later: a PiP window being closed also stops the activity (AwayBehaviour tells them apart).
            Handler(Looper.getMainLooper()).postDelayed({
                if (!a.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED) && !a.isInPictureInPictureMode) away.onLeft(screenOff)
            }, LEFT_CHECK_MS)
        }
    }
    // Leaving PiP: closing the window leaves the activity stopped (the stream does as Settings says); expanding it
    // means "show me this stream", so a stream from the mini player opens its channel screen.
    val inPip = rememberIsInPip { a ->
        away.onPipExit()
        Handler(Looper.getMainLooper()).postDelayed({
            if (!a.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) {
                away.onPipClosed()
            } else {
                val channel = latestPlaying
                if (channel != null && !latestOnChannel) openChannel(nav, channel.login)
            }
        }, 500)
    }
    LaunchedEffect(inPip) { if (inPip) away.onPipEntered() }

    val actions = remember(nav) {
        AppActions(
            openChannel = { host.warm(it); navigateToChannel(nav, it) },
            followRaid = { login, from -> host.warm(login); navigateToChannel(nav, login, replacing = from) },
            openProfile = { navigateToProfile(nav, it) },
            // Unless that video's player is on top already (a second tap before the first one's screen is up).
            openCatchUp = { nav.navigate(CatchUpRoute) { launchSingleTop = true } },
            openVideo = { route ->
                val top = nav.currentBackStackEntry?.takeIf { it.destination.hasRoute<VideoRoute>() }?.toRoute<VideoRoute>()
                if (top == null || top.kind != route.kind || top.id != route.id || top.startSeconds != route.startSeconds) nav.navigate(route)
            },
            stopStream = host::close,
            watchChannel = { host.warm(it); openChannel(nav, it) },
            openSignedInPage = { login, id, purpose -> nav.navigate(ChannelPageRoute(login, false, purpose.name, id)) { launchSingleTop = true } },
            openCategory = { id, name -> nav.navigate(CategoryRoute(id, name)) { launchSingleTop = true } },
            openModQueues = { nav.navigate(app.ultraviolet.ui.mod.AllQueuesRoute) { launchSingleTop = true } },
            openRelogin = { nav.navigate(ReloginRoute) { launchSingleTop = true } },
            logIn = logIn,
            openDebug = { nav.navigate(DebugRoute) { launchSingleTop = true } },
            openTwitchCheck = { nav.navigate(TwitchCheckRoute) { launchSingleTop = true } },
            openWebLogin = { nav.navigate(WebLoginRoute) { launchSingleTop = true } },
            // Back to the start screen (where it is in the back stack), whose Browse page then searches the tag.
            openTagSearch = { tag ->
                TagSearchRequests.request(tag)
                if (!nav.popBackStack(FollowingRoute, inclusive = false)) nav.navigate(FollowingRoute) { launchSingleTop = true }
            },
            warmStream = host::warm,
        )
    }
    val dock = rememberSaveable(saver = MiniDock.Saver) { MiniDock() }
    val motion = remember { NavMotion(isChannel = { it.hasRoute<ChannelRoute>() }, handoff = { dock.handoff }, handoffDelay = { dock.handoffDelayMs }, expanding = { dock.expanding }) }
    // What the mini window will look like and where it will sit, for the channel screen to shrink into: over the
    // start screen it keeps clear of the floating tab bar (a channel opened from a link goes back there too).
    val below = if (onChannelScreen) nav.previousBackStackEntry else entry
    val aboveTabBar = !inPip && (below == null || below.destination.hasRoute<FollowingRoute>())
    SideEffect {
        dock.bottomExtra = if (aboveTabBar) TAB_BAR_ROOM else 0.dp
        dock.compact = choices.lurking || choices.audioOnly
    }
    // The mini player waits until the channel screen has finished leaving (its exit animation), so it doesn't
    // flash up for a stream that stops when the channel closes, and appears where the shrinking screen went.
    val visibleEntries by nav.visibleEntries.collectAsStateWithLifecycle()
    // Shrunk into the window's place (the channel screen leaves first, then shrinks): the window takes over once
    // it's there, fading in over the channel screen.
    val channelOnScreen = onChannelScreen || (!(dock.handoff && dock.handoffReady) && visibleEntries.any { it.destination.hasRoute<ChannelRoute>() })
    LaunchedEffect(onChannelScreen, visibleEntries) {
        // Also once a channel screen stands alone (opened again before the last one was gone, or the one under it):
        // left on, the next closing passed for a shrink, and the screen went without moving.
        val settled = if (onChannelScreen) visibleEntries.size == 1 else visibleEntries.none { it.destination.hasRoute<ChannelRoute>() }
        if (settled) {
            dock.handoff = false
            dock.handoffReady = false
        }
    }
    // Channel screens that are gone (once their exit animation is over) let their view models go, unless their
    // stream plays on (ChannelScreenStores). The whole back stack is only public as this flow (library-restricted, but
    // what NavHost itself reads); entry lifecycles would miss a covered screen popped after a rotation.
    @SuppressLint("RestrictedApi")
    val backStack by nav.currentBackStack.collectAsStateWithLifecycle()
    LaunchedEffect(backStack, visibleEntries) {
        host.pruneChannelScreens((backStack + visibleEntries).mapTo(HashSet()) { it.id })
    }

    // Chat links here: a clip or video in the app's player, a channel like a search result (stream or channel page).
    // A clip or video link opened from another app (MainActivity): into the player once the screens are up.
    LaunchedEffect(actions) {
        app.ultraviolet.ui.video.ExternalVideoLinks.pending.collect { route ->
            if (route != null) {
                app.ultraviolet.ui.video.ExternalVideoLinks.pending.value = null
                actions.openVideo(route)
            }
        }
    }
    // From the notification of a channel put in the multi-view there (notify/LiveActions).
    LaunchedEffect(nav) {
        app.ultraviolet.notify.OpenMultiView.pending.collect { open ->
            if (open) {
                app.ultraviolet.notify.OpenMultiView.pending.value = false
                nav.navigate(MultiViewRoute) { launchSingleTop = true }
            }
        }
    }
    // A notification's Listen started another channel than the one whose screen is open: its screen goes there too.
    LaunchedEffect(actions) {
        app.ultraviolet.playback.BackgroundListen.started.collect { login ->
            val top = nav.currentBackStackEntry?.takeIf { it.destination.hasRoute<ChannelRoute>() }?.toRoute<ChannelRoute>()?.login
            if (top != null) actions.followRaid(login, top)
        }
    }
    val channelLinks: app.ultraviolet.ui.common.ChannelLinkViewModel = hiltViewModel()
    val linkContext = LocalContext.current
    val links = remember(actions, linkContext) {
        ChatLinks.Handler(
            linkContext,
            openVideo = actions.openVideo,
            openChannel = { login -> channelLinks.open(login) { l, live -> if (live) actions.openChannel(l) else actions.openProfile(l) } },
        )
    }
    // On a screen of its own, and beside the stream on a wide window.
    val homeScreen: @Composable (openChannel: (String) -> Unit, sidePane: Boolean) -> Unit = { openChannel, sidePane ->
        HomeScreen(
            guest = guest,
            openChannel = openChannel,
            openWebLogin = { nav.navigate(WebLoginRoute) { launchSingleTop = true } },
            openModeration = { nav.navigate(ModerationRoute) { launchSingleTop = true } },
            openModChannel = { nav.navigate(ModChannelRoute(it.id, it.login, it.name)) { launchSingleTop = true } },
            openStreamManager = { nav.navigate(StreamManagerRoute) { launchSingleTop = true } },
            openCategory = { actions.openCategory(it.id, it.name) },
            openMultiView = { nav.navigate(MultiViewRoute) { launchSingleTop = true } },
            sidePane = sidePane,
        )
    }
    CompositionLocalProvider(
        LocalPlayer provides player, LocalAppActions provides actions, LocalMiniDock provides dock, LocalUriHandler provides links,
    ) {
        Box(Modifier.fillMaxSize()) {
            // Remembered by the navigation for all of its screens; each screen then has its own owner.
            CompositionLocalProvider(LocalViewModelStoreOwner provides host.screens) {
                NavHost(
                    nav,
                    startDestination = FollowingRoute,
                    // Opaque, in the Surface's own colour: the presence page sits behind the NavHost (PresenceLayer), and
                    // screens with see-through parts (the channel screen's chat) showed it through them.
                    modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface),
                    enterTransition = motion.enter,
                    exitTransition = motion.exit,
                    popEnterTransition = motion.popEnter,
                    popExitTransition = motion.popExit,
                    // The back gesture's own: without them it gets the library's (the page shrinks and is gone).
                    predictivePopEnterTransition = motion.gestureEnter,
                    predictivePopExitTransition = motion.gestureExit,
                ) {
                    // The start screen: Following / Browse / Moderation pages (ui/home).
                    cardScreen<FollowingRoute> {
                        homeScreen(actions.openChannel, false)
                    }
                    cardScreen<MultiViewRoute> {
                        MultiViewScreen(
                            onBack = { nav.popBackStack() },
                            openChannel = { navigateToChannel(nav, it) },
                        )
                    }
                    cardScreen<CategoryRoute> { CategoryScreen(onBack = { nav.popBackStack() }, openChannel = actions.openChannel) }
                    cardScreen<ChannelPageRoute> { ChannelPageScreen(it.toRoute(), onBack = { nav.popBackStack() }) }
                    cardScreen<ChannelProfileRoute> { ChannelProfileScreen(onBack = { nav.popBackStack() }) }
                    cardScreen<VideoRoute> { VideoPlayerScreen(onBack = { nav.popBackStack() }) }
                    cardScreen<CatchUpRoute> { app.ultraviolet.ui.catchup.CatchUpScreen(onBack = { nav.popBackStack() }) }
                    cardScreen<ReloginRoute> { ReloginScreen(onDone = { nav.popBackStack() }) }
                    cardScreen<DebugRoute> { DebugScreen(onBack = { nav.popBackStack() }) }
                    cardScreen<TwitchCheckRoute> { TwitchCheckScreen(onBack = { nav.popBackStack() }) }
                    moderationGraph(nav)
                    streamManagerGraph(nav)
                    cardScreen<SettingsRoute> {
                        SettingsScreen(
                            onBack = { nav.popBackStack() },
                            openWebLogin = { nav.navigate(WebLoginRoute) { launchSingleTop = true } },
                        )
                    }
                    cardScreen<WebLoginRoute> { WebLoginScreen(onDone = { nav.popBackStack() }) }
                    cardScreen<ChannelRoute>(
                        // twitch.tv/<channel> links (from notifications, or shared links when enabled in Android's
                        // "Open by default" settings) open the channel here.
                        deepLinks = TWITCH_HOSTS.map { host -> navDeepLink<ChannelRoute>(basePath = "https://$host") },
                        fromBottom = true,
                    ) { screen ->
                        // Its view models outlive the screen while its stream plays on in the mini player or PiP, so
                        // chat stays connected and picks up where it was when the screen opens again (ChannelScreenStores).
                        val owner = remember(screen) { host.channelScreens.owner(screen, screen.toRoute<ChannelRoute>().login, host.channel.value?.login) }
                        val channelScreen = @Composable {
                            CompositionLocalProvider(LocalViewModelStoreOwner provides owner) {
                                ChannelScreen(
                                    guest = guest,
                                    onBack = { if (!nav.popBackStack()) nav.navigate(FollowingRoute) },
                                    openMultiView = { nav.navigate(MultiViewRoute) { launchSingleTop = true } },
                                )
                            }
                        }
                        // Wide windows (tablets, unfolded foldables on their side): the start screen stays beside the
                        // channel, with its own view models (the start screen's back stack entry); a channel opened from
                        // it takes the current channel's place.
                        androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxSize()) {
                            val homeEntry = remember(nav, screen) { runCatching { nav.getBackStackEntry<FollowingRoute>() }.getOrNull() }
                            if (!inPip && homeEntry != null && maxWidth >= SIDE_PANE_MIN_WIDTH && maxHeight >= SIDE_PANE_MIN_HEIGHT) {
                                val sideOpen = remember(nav, actions) {
                                    { login: String ->
                                        host.warm(login)
                                        val top = nav.currentBackStackEntry?.takeIf { it.destination.hasRoute<ChannelRoute>() }?.toRoute<ChannelRoute>()?.login
                                        if (!top.equals(login, ignoreCase = true)) nav.navigate(ChannelRoute(login)) { popUpTo<ChannelRoute> { inclusive = true } }
                                    }
                                }
                                val sideActions = remember(actions, sideOpen) { actions.copy(openChannel = sideOpen) }
                                androidx.compose.foundation.layout.Row(Modifier.fillMaxSize()) {
                                    CompositionLocalProvider(LocalViewModelStoreOwner provides homeEntry, LocalAppActions provides sideActions) {
                                        Box(Modifier.width(SIDE_PANE_WIDTH).fillMaxHeight()) {
                                            homeScreen(sideOpen, true)
                                        }
                                    }
                                    androidx.compose.material3.VerticalDivider()
                                    Box(Modifier.weight(1f).fillMaxHeight()) { channelScreen() }
                                }
                            } else {
                                channelScreen()
                            }
                        }
                    }
                }
            }
            // The stream keeps going over the other screens after leaving its channel (see ChannelScreen).
            val channel = playing
            // While it fades out after the stream ended, it keeps showing the last channel.
            val lastChannel = remember { arrayOfNulls<PlayingChannel>(1) }
            // And its form: the choices are reset with the stream, which turned the small pill into the big window.
            val lastChoices = remember { arrayOf(choices) }
            if (channel != null) {
                lastChannel[0] = channel
                lastChoices[0] = choices
            }
            // Raids and stream end keep being heard for the channel in the mini player (its screen's view models).
            val liveOwner = if (player != null && channel != null && !channelOnScreen) remember(channel.login, backStack) { host.channelScreens.existing(channel.login) } else null
            if (liveOwner != null) {
                // A raid doesn't take the user off a purchase or a login half way (the page's state would be lost).
                val busy = entry?.destination?.let { it.hasRoute<ChannelPageRoute>() || it.hasRoute<WebLoginRoute>() || it.hasRoute<ReloginRoute>() } == true
                androidx.compose.runtime.key(liveOwner) { app.ultraviolet.ui.live.MiniPlayerLiveEffects(liveOwner, mayFollow = !busy) }
            }
            val miniRaid = if (liveOwner != null && channel != null) androidx.compose.runtime.key(liveOwner) { app.ultraviolet.ui.live.rememberMiniRaid(liveOwner, channel.login) } else null
            val miniShown = player != null && channel != null && !channelOnScreen
            // Picked as it comes or goes and kept until it has: what they depend on changes on the way.
            val miniEnter = remember(miniShown) {
                // Handed over by the channel screen that shrank into its place and size: only a quick fade.
                if (dock.handoff) fadeIn(tween(Motion.SHORT)) else fadeIn(Motion.enter()) + scaleIn(Motion.enter(), initialScale = 0.85f, transformOrigin = MINI_ORIGIN)
            }
            val density = LocalDensity.current
            val expandScope = rememberCoroutineScope()
            val opening = remember { arrayOfNulls<Job>(1) }
            val miniExit = remember(miniShown) {
                when {
                    // Tapped: the channel screen grows out of it, so it just fades away on top.
                    dock.expanding -> fadeOut(tween(Motion.SHORT))
                    // Closed, or the stream ended: off over the nearer edge, all the way.
                    channel == null -> slideOutHorizontally(Motion.slide()) { width -> dock.wayOut(width, density) }
                    else -> fadeOut(Motion.exit()) + scaleOut(Motion.exit(), targetScale = 0.85f, transformOrigin = MINI_ORIGIN)
                }
            }
            AnimatedVisibility(
                visible = miniShown,
                enter = miniEnter,
                exit = miniExit,
                modifier = Modifier.fillMaxSize(),
            ) {
                val shown = channel ?: lastChannel[0]
                if (player != null && shown != null) {
                    // In PiP the mini player's own video fills the window (same surface: no black flash).
                    MiniPlayer(
                        player = player,
                        channel = shown,
                        choices = lastChoices[0],
                        onExpand = {
                            if (opening[0]?.isActive != true) opening[0] = expandScope.launch {
                                // Its picture first (a frame or so), for the channel screen's new video surface.
                                dock.still = if (dock.compact) null else VideoStill.of(player, view)
                                // Closed, or a channel opened some other way meanwhile.
                                if (latestPlaying?.login != shown.login || latestOnChannel) return@launch
                                dock.handoff = false
                                dock.handoffReady = false
                                dock.expanding = true
                                openChannel(nav, shown.login)
                            }
                        },
                        onClose = host::close,
                        // Above the start screen's floating tab bar (not in the PiP window).
                        modifier = if (!inPip && entry?.destination?.hasRoute<FollowingRoute>() == true) Modifier.padding(bottom = TAB_BAR_ROOM) else Modifier,
                        inPip = inPip,
                        adBreak = host.adBreak.collectAsStateWithLifecycle().value,
                        raid = miniRaid,
                    )
                }
            }
            app.ultraviolet.presence.PresenceLayer(player, entry?.destination, inPip) // Twitch presence (opt-in): hidden page behind NavHost, panel, notes
            if (!inPip) app.ultraviolet.ui.whispers.WhispersHost() // whispers window (home menu, user card, notification)
            if (!inPip) app.ultraviolet.ui.shouts.ShoutsHost() // Shouts window (home menu, stream manager, notification)
            if (!inPip) app.ultraviolet.ui.drops.DropsHost() // drops window (home menu, pop-up on the player, notification)
            if (!inPip) app.ultraviolet.ui.onboarding.IntroHost() // first-run intro (and again from Settings)
        }
    }
}

/** Back to [login]'s channel screen if it's still in the back stack, else a new one. */
private fun openChannel(nav: NavHostController, login: String) {
    // (No warm-up here: this is the stream that already plays, or a link whose stream the screen finds at once.)
    if (!nav.popBackStack(ChannelRoute(login), inclusive = false)) navigateToChannel(nav, login)
}

/**
 * A new channel screen for [login] on top, unless that channel's screen already is. Not `launchSingleTop`: from
 * another channel's screen (a raid followed or "Go now", a channel opened from chat) that kept the screen on top,
 * entry id and all, so it kept that channel's view models (ChannelScreenStores is keyed by entry id) and stayed there.
 * [replacing]: when that channel's screen is the one on top (the raider, for a raid), the new screen takes its place,
 * so back goes to whatever was before it (the Following page, say).
 */
private fun navigateToChannel(nav: NavHostController, login: String, replacing: String? = null) {
    val top = nav.currentBackStackEntry?.takeIf { it.destination.hasRoute<ChannelRoute>() }?.toRoute<ChannelRoute>()?.login
    if (top.equals(login, ignoreCase = true)) return
    nav.navigate(ChannelRoute(login)) {
        if (replacing != null && top.equals(replacing, ignoreCase = true)) popUpTo<ChannelRoute> { inclusive = true }
    }
}

/**
 * [login]'s page on top, unless it already is. Not `launchSingleTop`: that keeps the entry (and its view model) of a
 * different channel's page on top (see [navigateToChannel]).
 */
private fun navigateToProfile(nav: NavHostController, login: String) {
    val top = nav.currentBackStackEntry?.takeIf { it.destination.hasRoute<ChannelProfileRoute>() }?.toRoute<ChannelProfileRoute>()?.login
    if (top.equals(login, ignoreCase = true)) return
    nav.navigate(ChannelProfileRoute(login))
}

/** Room the mini window keeps under it on the start screen (its floating tab bar). */
private val TAB_BAR_ROOM = 72.dp

/** How long after the app stops it counts as left (a closing PiP window stops it too, and is told apart). */
private const val LEFT_CHECK_MS = 700L

private val TWITCH_HOSTS = listOf("www.twitch.tv", "twitch.tv", "m.twitch.tv")

/** The mini player grows out of (and shrinks into) its corner. */
private val MINI_ORIGIN = TransformOrigin(0.92f, 0.92f)

/** From this window width up, the start screen stays beside an open channel. */
private val SIDE_PANE_MIN_WIDTH = 840.dp
/** And this height: a phone on its side is as wide, but the video would be a small strip there. */
private val SIDE_PANE_MIN_HEIGHT = 480.dp
/** The start screen's width beside a channel (a phone's). */
private val SIDE_PANE_WIDTH = 360.dp
