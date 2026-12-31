package app.ultraviolet.ui.channel

import app.ultraviolet.ui.chat.GlidingColumn
import app.ultraviolet.settings.FoldPart
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.runtime.derivedStateOf
import androidx.compose.foundation.ScrollState
import androidx.activity.compose.BackHandler
import android.content.res.Configuration
import androidx.activity.compose.LocalActivity
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.BookmarkBorder
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.movableContentOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.foundation.layout.size
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.layout
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.unit.TextUnit
import app.ultraviolet.ui.common.LightStatusBarIcons
import app.ultraviolet.ui.common.rememberFullscreenToggle
import coil3.compose.AsyncImage
import androidx.compose.ui.graphics.Color
import app.ultraviolet.ui.nav.splitCard
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.Player
import app.ultraviolet.R
import app.ultraviolet.settings.PlayerBackAction
import app.ultraviolet.settings.pipAllowed
import app.ultraviolet.ui.player.LocalPlayer
import app.ultraviolet.ui.player.rememberPlayerUiViewModel
import app.ultraviolet.ui.channelextras.ChannelExtrasRow
import app.ultraviolet.playback.streamMediaItem
import app.ultraviolet.twitch.helix.Stream
import app.ultraviolet.ui.common.LocalPip
import app.ultraviolet.ui.common.Motion
import app.ultraviolet.ui.common.rememberCrossfadeImage
import app.ultraviolet.ui.home.LocalHomeDrawer
import app.ultraviolet.ui.home.homeDrawerSwipe
import app.ultraviolet.ui.nav.LocalAppActions
import app.ultraviolet.ui.player.chatSwipe
import app.ultraviolet.ui.common.compactCount
import app.ultraviolet.ui.common.rememberIsInPip
import app.ultraviolet.ui.common.uptime
import app.ultraviolet.ui.mod.ChannelModBar
import app.ultraviolet.ui.mod.ChannelModDialogs
import app.ultraviolet.ui.mod.ChannelModViewModel
import app.ultraviolet.ui.mod.CommandQuestionDialog
import app.ultraviolet.ui.mod.ModSnackbarHost
import app.ultraviolet.ui.mod.PinnedMessageBanner
import app.ultraviolet.ui.mod.rememberChatModHooks
import app.ultraviolet.ui.chat.ChannelChatDialogs
import app.ultraviolet.ui.chat.ChannelChatViewModel
import app.ultraviolet.ui.chat.ChatBanners
import app.ultraviolet.ui.chat.FloatingChatButtons
import app.ultraviolet.ui.chat.ModCardHistoryText
import app.ultraviolet.ui.chat.ModCardViewerActions
import app.ultraviolet.ui.chat.rememberChatDecor
import app.ultraviolet.ui.common.FullscreenSystemBars
import app.ultraviolet.ui.drops.DropPopupBar
import kotlin.math.roundToInt

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ChannelScreen(
    onBack: () -> Unit,
    guest: Boolean = false,
    openMultiView: () -> Unit = {},
    vm: ChannelViewModel = hiltViewModel(),
    modVm: ChannelModViewModel = hiltViewModel(),
    chatVm: ChannelChatViewModel = hiltViewModel(),
) {
    val modHooks = rememberChatModHooks(modVm)
    val decor = rememberChatDecor(chatVm, vm)
    val state by vm.state.collectAsStateWithLifecycle()
    val badges by vm.badges.collectAsStateWithLifecycle()
    val earlier by vm.earlier.collectAsStateWithLifecycle()
    val adBreak by vm.adBreak.collectAsStateWithLifecycle()
    val blockAds by vm.blockAds.collectAsStateWithLifecycle()
    val supportMode by vm.supportMode.collectAsStateWithLifecycle()
    val prefs by vm.playbackPrefs.collectAsStateWithLifecycle()
    val choices by vm.choices.collectAsStateWithLifecycle()
    val stats by vm.stats.collectAsStateWithLifecycle()
    val saved by vm.saved.collectAsStateWithLifecycle()
    val savedQuality by vm.savedQuality.collectAsStateWithLifecycle()
    // The player menu's Rewind… (Rewind.kt).
    var rewind by remember { mutableStateOf(false) }
    if (rewind) state.user?.let { u -> RewindDialog(u, state.stream, onDismiss = { rewind = false }) }
    // Who else is live (StreamSwitcher.kt): a panel over the video in landscape, else a sheet over the chat.
    var switching by remember { mutableStateOf(false) }
    val player = LocalPlayer.current
    val pip = LocalPip.current
    val activity = LocalActivity.current
    val landscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
    val inPip = rememberIsInPip()
    val title = state.user?.displayName ?: state.login

    DisposableEffect(vm) {
        vm.onShown()
        onDispose { vm.onHidden() }
    }
    // Opening a channel replaces whatever the mini player was playing, even before (or if) this one plays.
    LaunchedEffect(player) {
        val other = player?.currentMediaItem?.mediaId
        if (player != null && other != null && other != state.login) vm.endPlayback(player)
    }
    // Start the stream once both the URL and the player are there.
    LaunchedEffect(player, state.video) {
        val video = state.video
        if (player != null && video is VideoState.Ready) {
            if (player.currentMediaItem?.mediaId != state.login || player.playbackState == Player.STATE_IDLE) {
                player.setMediaItem(streamMediaItem(state.login, video.url, title, state.stream, state.user?.profileImageUrl))
                player.prepare()
            }
            player.play()
            vm.playbackStarted()
        }
    }
    // The stream ended in full screen, with nothing beside the black picture: who else is live comes up by itself.
    var played by remember { mutableStateOf(false) }
    LaunchedEffect(state.video) {
        if (state.video is VideoState.Offline && played && landscape && !inPip && !prefs.chatInLandscape) switching = true
        played = state.video is VideoState.Ready
    }
    // Leaving the channel: the stream goes on in the mini player (if that's on and it plays), else it stops.
    // PiP and keeping the screen on are handled app-wide (AppNav), as the mini player needs them too.
    val ready = state.video is VideoState.Ready
    val playable by rememberUpdatedState(ready)
    val miniPlayer by rememberUpdatedState(prefs.miniPlayer)
    // Pulled down (or the chevron): the user asked for the mini player, whatever the setting says.
    val minimizing = remember { mutableStateOf(false) }
    // Back set to "close the player" (Settings › Picture-in-picture & background): the stream stops with the screen.
    val closing = remember { mutableStateOf(false) }
    DisposableEffect(player) {
        onDispose {
            val keep = playable && !closing.value && (miniPlayer || minimizing.value)
            // Only this channel's own stream: another channel screen may already have started its own.
            if (!keep && player != null && player.currentMediaItem?.mediaId == state.login) vm.endPlayback(player)
        }
    }
    FullscreenSystemBars(activity, landscape)
    val toggleFullscreen = rememberFullscreenToggle(activity)

    val minimize = rememberMinimizeState()
    // Called once the screen has shrunk into the mini window's spot (by a swipe, or the chevron below).
    val onMinimize = {
        minimizing.value = true
        onBack()
    }
    val canMinimize = ready && !inPip && !minimize.leaving // on its way out: back is for the screen under it
    // While it shrinks, the screen it covers shows behind it (its last picture, see NavMotion's Backdrop).
    DisposableEffect(minimize) {
        val stop = app.ultraviolet.ui.nav.Backdrop.want { minimize.progress > 0f }
        onDispose { stop() }
    }
    // Back while the stream plays, as Settings › Picture-in-picture & background says. With the mini player: the same
    // shrink into it, instead of the screen sliding off first.
    val uiPrefs by rememberPlayerUiViewModel().prefs.collectAsStateWithLifecycle()
    val pipAllowed = pip?.supported == true && uiPrefs.pipAllowed(choices.lurking, choices.lurkSound)
    BackHandler(enabled = canMinimize && prefs.miniPlayer && !landscape && uiPrefs.playerBack == PlayerBackAction.MiniPlayer) {
        minimize.collapse(onMinimize)
    }
    BackHandler(enabled = canMinimize && (uiPrefs.playerBack == PlayerBackAction.Pip || uiPrefs.playerBack == PlayerBackAction.Background)) {
        // PiP isn't offered while lurking muted (unless Settings says so): out of the app without a window then.
        if (uiPrefs.playerBack == PlayerBackAction.Pip && pipAllowed) pip.enter()
        else if (pip != null) pip.leaveWithoutPip() else activity?.moveTaskToBack(true)
    }
    BackHandler(enabled = canMinimize && uiPrefs.playerBack == PlayerBackAction.Close) {
        closing.value = true
        onBack()
    }
    // Stream info: folded/unfolded by swipes on it and on the player, remembered (StreamInfoSwipes). In landscape the
    // title shows and hides with the player controls; the stats above the chat fold the same way as in portrait.
    // A swipe that goes on folds the event bars over the chat too, or first where it starts on them (FoldDrag).
    val focus = prefs.focus
    val showStats = prefs.showStats && !focus
    val portraitInfo = rememberFoldState(FoldPart.Info, state.login, vm.folds, focus)
    val landscapeInfo = rememberFoldState(FoldPart.LandscapeStats, state.login, vm.folds, focus)
    val bars = rememberFoldState(FoldPart.Bars, state.login, vm.folds, focus)
    val landscapeStats = landscape && prefs.chatInLandscape && showStats && ready
    // Lurking with the video folded away: a slim bar in its place, chat gets the room (in landscape too).
    val lurkCollapsed = choices.lurking && prefs.lurkCollapses && !inPip
    val videoSwipes = uiPrefs.videoSwipes
    // Wide windows (below) have the info and the chat side by side: each folds by itself.
    val window = LocalWindowInfo.current.containerDpSize
    val sideBySide = !landscape && !lurkCollapsed && isWide(window.width, window.height)
    val info = when {
        !landscape || lurkCollapsed -> portraitInfo
        landscapeStats -> landscapeInfo
        else -> null
    }
    val notch = with(LocalDensity.current) { FOLD_NOTCH.toPx() }
    // In focus the bars stay away altogether.
    val barsMove = !focus && (!landscape || prefs.chatInLandscape || lurkCollapsed)
    val infoDrag = remember(info, bars, barsMove, sideBySide, notch) {
        if (info != null) FoldDrag(info, bars.takeIf { barsMove && !sideBySide }, notch) else if (barsMove) FoldDrag(bars, null, notch) else null
    }
    val barsDrag = remember(info, bars, sideBySide, notch) { FoldDrag(bars, info.takeIf { !sideBySide }, notch) }
    val swipes = rememberPlayerSwipes(
        info = infoDrag,
        minimize = minimize,
        canMinimize = canMinimize,
        onMinimize = onMinimize,
    )
    val actions = LocalAppActions.current
    // The start screen, pulled out over this one (HomeDrawer).
    val drawer = LocalHomeDrawer.current
    val playerBoxContent = @Composable { modifier: Modifier ->
        PlayerBox(
            player = player,
            video = state.video,
            title = title,
            landscape = landscape,
            inPip = inPip,
            chatVisible = prefs.chatInLandscape,
            onBack = onBack,
            onRetry = vm::retry,
            onPip = pip?.takeIf { pipAllowed && ready }?.let { { it.enter() } },
            onToggleFullscreen = toggleFullscreen,
            onToggleChat = { vm.setChatInLandscape(!prefs.chatInLandscape) },
            adBreak = adBreak,
            showSupportToggle = blockAds && state.user != null,
            supportMode = supportMode,
            onSupportMode = vm::setSupportMode,
            menu = PlayerMenu(
                audioOnly = choices.audioOnly,
                lowLatency = prefs.lowLatency,
                showStats = prefs.showStats,
                lurking = choices.lurking,
                onAudioOnly = vm::setAudioOnly,
                onLowLatency = { vm.setLowLatency(it) },
                onShowStats = { vm.setShowStats(it) },
                onLurk = vm::setLurking,
                focus = focus,
                onFocus = { vm.setFocus(it) },
                savedQuality = savedQuality,
                onQuality = { vm.saveQuality(it) },
                onMultiView = { vm.addToMultiView(openMultiView) },
                onRewind = state.user?.let { { rewind = true } },
            ),
            onRefresh = vm::refreshPlayback,
            onVolumeChosen = { vm.saveVolume(it) },
            onMinimize = if (canMinimize) ({ minimize.collapse(onMinimize) }) else null,
            viewers = state.stream?.let { compactCount(it.viewerCount) },
            modifier = modifier.playerSwipes(swipes, enabled = !inPip && videoSwipes && !switching, systemEdge = if (landscape) SYSTEM_EDGE else 0.dp)
                .chatSwipe(enabled = landscape && !inPip && videoSwipes && !switching, chatShown = prefs.chatInLandscape, onChat = { vm.setChatInLandscape(it) })
                .homeDrawerSwipe(drawer, enabled = !inPip && videoSwipes && !switching, chatBeside = landscape && prefs.chatInLandscape, fromEdge = landscape),
            infoOverlay = if (landscape) {
                { controlsVisible ->
                    StreamInfoOverlay(
                        state.stream, title, state.user?.profileImageUrl, controlsVisible,
                        insets = WindowInsets.displayCutout.only(if (prefs.chatInLandscape) WindowInsetsSides.Start else WindowInsetsSides.Horizontal),
                    ) {
                        // Tags, follow, go-live bell and the channel menu, as under the title in portrait.
                        if (!focus) Column {
                            ChannelExtrasRow(state.user, state.stream, vm::onFollowChanged, overVideo = true)
                            // The bar under the player (and its streak chip) isn't shown with chat hidden: the chip comes here.
                            if (!prefs.chatInLandscape) {
                                androidx.compose.runtime.CompositionLocalProvider(androidx.compose.material3.LocalContentColor provides androidx.compose.ui.graphics.Color.White) {
                                    app.ultraviolet.ui.chat.VideoStreakChip(chatVm)
                                }
                            }
                        }
                    }
                }
            } else {
                null
            },
            bottomOverlay = {
                Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                    // Over the chat otherwise (LiveStreamBanners).
                    if (landscape && !prefs.chatInLandscape) app.ultraviolet.ui.live.RaidOverVideo(state.login)
                    if (!focus) DropPopupBar() // the drop this stream earns (twitch.tv login)
                }
            },
            onSwitch = { switching = true },
            onMenu = if (drawer?.available == true) drawer::open else null,
            panel = { StreamSwitcherPanel(switching && landscape && !inPip, state.login, state.stream, onDismiss = { switching = false }) },
            panelOpen = switching && landscape,
        )
    }
    // The player moves between the layouts below (portrait, landscape, PiP) instead of being created anew in
    // each: its video surface survives entering and leaving PiP and rotating, so there's no black flash.
    val latestPlayerBox by rememberUpdatedState(playerBoxContent)
    val playerBox = remember { movableContentOf { modifier: Modifier -> latestPlayerBox(modifier) } }
    val infoBoxes = @Composable {
        if (showStats && ready) LiveInfoBoxes(stats, onJumpToLive = vm::jumpToLive)
    }
    val inputBounds = remember { ChatInputBounds() }
    val focusManager = LocalFocusManager.current
    // The message box, hidden by holding the badge button; a swipe up on the chat (or its handle) shows it again.
    var inputHidden by rememberSaveable { mutableStateOf(false) }
    val showInput = rememberSwipeUpToShowInput(enabled = inputHidden && !guest) { inputHidden = false }
    val chatInput = @Composable {
        if (guest) GuestChatNotice() else ChatInput(vm, state.replyTo?.let { "@${it.login}" }, inputBounds, inputHidden, { inputHidden = it })
    }
    // Title, extras row and info boxes, foldable by a swipe up (portrait and lurk layouts).
    val streamInfo = @Composable {
        Foldable(
            portraitInfo, infoDrag ?: barsDrag,
            peek = { StreamInfoPeek(state.stream?.title?.ifBlank { null } ?: title, onExpand = { portraitInfo.animateTo(true) }) },
        ) {
            Column(Modifier.fillMaxWidth().animateContentSize(Motion.move())) {
                StreamInfo(
                    state.stream, title, saved, state.user?.profileImageUrl,
                    onToggleSaved = vm::toggleSaved.takeIf { state.user != null },
                    loading = state.user == null && !state.notFound,
                    onProfile = { actions.openProfile(state.login) }.takeIf { state.user != null },
                )
                // The row appears once the channel is known: its room is kept meanwhile, so nothing jumps.
                Box(Modifier.fillMaxWidth().heightIn(min = EXTRAS_ROW).background(MaterialTheme.colorScheme.surfaceContainer)) {
                    ChannelExtrasRow(state.user, state.stream, vm::onFollowChanged) // tags, follow, go-live bell, channel page (ui/channelextras)
                }
                infoBoxes()
            }
        }
    }
    // Chat banners (Shared Chat, polls, ...) grow and shrink instead of pushing the chat in one jump.
    val chatBanners = @Composable { scroll: ScrollState ->
        GlidingColumn { app.ultraviolet.ui.live.LiveStreamBanners(vm) }
        // More banners than fit scroll (ChatStack): then swipes on them do that, and the others fold them.
        val swipes by remember(scroll, bars) { derivedStateOf { scroll.maxValue == 0 || bars.fraction < 1f } }
        ChatBanners(chatVm, vm, focus = focus) { content ->
            Foldable(
                bars, barsDrag, peek = { EventBarsPeek(onExpand = { bars.animateTo(true) }) }, swipes = swipes,
                // Under the folded stream info its strip is there for both.
                peekShown = { if (focus) 0f else if (sideBySide) 1f else info?.fraction ?: 1f },
                content = content,
            )
        }
    }
    // The chat, its mod bar and input: the same in every layout but for what sits above it and the text size.
    // Typing: the keyboard takes the lower half, so the stream info, chat banners and pinned message fold away (kept,
    // not dropped, so nothing they run restarts) and the chat's newest lines stay in sight above the box. The video
    // stays as it is: the chat only ever gives up its own room.
    val typing = WindowInsets.isImeVisible && inputBounds.focused
    val chatPane: @Composable ColumnScope.(top: @Composable () -> Unit, fontSize: TextUnit) -> Unit = { top, fontSize ->
        ChatStack(
            top = { Box(Modifier.foldedAway(typing)) { top() } },
            // The moderator's pinned message sits above the chat with the other banners, not over it, so it never
            // hides the top lines or "Load earlier messages".
            banners = { scroll ->
                Column(Modifier.fillMaxWidth().foldedAway(typing)) {
                    PinnedMessageBanner(modVm)
                    chatBanners(scroll)
                }
            },
        ) {
            ChatList(
                vm.lines, badges, if (chatVm.loggedIn) vm::replyTo else null, Modifier.fillMaxSize().nestedScroll(showInput), fontSize = fontSize, mod = modHooks, decor = decor,
                earlier = earlier, onLoadEarlier = vm::loadEarlier,
                // Rewards and Bits & subs over the chat, clear of its newest lines (the points bar keeps its own).
                overlay = { roomBelow -> FloatingChatButtons(chatVm, roomBelow, hidden = typing || focus) },
            )
            ModSnackbarHost(modVm.snackbar, Modifier.align(Alignment.BottomCenter))
        }
        ChannelModBar(modVm)
        chatInput()
    }

    // Two cards: the player (with the status bar strip above it) and the chat (with the system bars and keyboard
    // below it), each opaque, so nothing under the screen shows through the chat while it slides in or out or
    // shrinks into the mini window. Opening and leaving, they move apart and together (NavMotion's splitCard).
    val surface = MaterialTheme.colorScheme.surface
    BoxWithConstraints(
        Modifier.fillMaxSize().minimizeTransform(minimize)
            .clearChatFocusOnTouchOutside(inputBounds, focusManager),
    ) {
        // Small or oddly shaped windows (split screen, foldables, big font): the video never takes more than
        // its share, so the chat and its box keep room; in landscape the chat panel narrows the same way.
        val videoMax = maxHeight * VIDEO_MAX_FRACTION
        val chatWidth = minOf(LANDSCAPE_CHAT_WIDTH, maxWidth * LANDSCAPE_CHAT_MAX_FRACTION)
        val wideVideoMax = maxHeight * WIDE_VIDEO_MAX_FRACTION
        val wideChatWidth = minOf(WIDE_CHAT_WIDTH, maxWidth * LANDSCAPE_CHAT_MAX_FRACTION)
        when {
            inPip -> Box(Modifier.fillMaxSize()) {
                playerBox(Modifier.fillMaxSize())
                app.ultraviolet.ui.live.RaidInPip(Modifier.align(Alignment.BottomCenter))
            }
            lurkCollapsed -> Column(Modifier.fillMaxSize()) {
                Column(Modifier.splitCard(fromTop = true).fillMaxWidth().background(surface).statusBarsPadding()) {
                    LurkBar(title, onStop = { vm.setLurking(false) }, Modifier.homeDrawerSwipe(drawer, enabled = videoSwipes, chatBeside = false, fromEdge = false))
                    if (!focus) DropPopupBar()
                }
                Column(Modifier.splitCard(fromTop = false).weight(1f).fillMaxWidth().background(surface).navigationBarsPadding().imePadding()) {
                    chatPane(streamInfo, 14.sp)
                }
            }
            landscape -> Row(Modifier.fillMaxSize()) {
                playerBox(Modifier.splitCard(fromTop = true).weight(1f).fillMaxHeight())
                if (prefs.chatInLandscape) {
                    Surface(Modifier.splitCard(fromTop = false).width(chatWidth).fillMaxHeight()) {
                        Column(Modifier.navigationBarsPadding().imePadding().windowInsetsPadding(WindowInsets.displayCutout.only(WindowInsetsSides.End))) {
                            chatPane({
                                if (landscapeStats) {
                                    Foldable(
                                        landscapeInfo, infoDrag ?: barsDrag,
                                        peek = { StreamInfoPeek(stringResource(R.string.info_stats_peek), onExpand = { landscapeInfo.animateTo(true) }) },
                                    ) { infoBoxes() }
                                }
                            }, 13.sp)
                        }
                    }
                }
            }
            // Unfolded foldables and other wide windows about as high as wide: video and stream info on the left, chat
            // beside them (as in landscape), instead of a phone's column with a wide, short chat. A tablet held
            // upright is high enough for that column, where the video gets the whole width and no room stays empty.
            isWide(maxWidth, maxHeight) -> Row(Modifier.fillMaxSize()) {
                Column(Modifier.splitCard(fromTop = true).weight(1f).fillMaxHeight().background(surface).statusBarsPadding().navigationBarsPadding()) {
                    Box(Modifier.fillMaxWidth().background(Color.Black), contentAlignment = Alignment.Center) {
                        playerBox(Modifier.heightIn(max = wideVideoMax).aspectRatio(16f / 9f))
                    }
                    streamInfo()
                }
                Surface(Modifier.splitCard(fromTop = false).width(wideChatWidth).fillMaxHeight()) {
                    Column(Modifier.statusBarsPadding().navigationBarsPadding().imePadding()) {
                        chatPane({}, 14.sp)
                    }
                }
            }
            else -> Column(Modifier.fillMaxSize()) {
                LightStatusBarIcons()
                Box(
                    Modifier.splitCard(fromTop = true).fillMaxWidth().background(Color.Black).statusBarsPadding(),
                    contentAlignment = Alignment.Center,
                ) {
                    playerBox(Modifier.heightIn(max = videoMax).aspectRatio(16f / 9f))
                }
                Column(Modifier.splitCard(fromTop = false).weight(1f).fillMaxWidth().background(surface).navigationBarsPadding().imePadding()) {
                    chatPane(streamInfo, 14.sp)
                }
            }
        }
    }
    // Sheets and dialogs are windows of their own, drawn over the picture-in-picture window too: none in PiP. What
    // was open (kept by the view models) comes back when the screen does.
    if (!inPip) {
        if (switching && !landscape) StreamSwitcherSheet(state.login, state.stream, onDismiss = { switching = false })
        // Moderators: user card and bot-wave dialog (see ui/mod), with the actions everyone has on the card.
        ChannelModDialogs(
            modVm,
            cardExtras = { card -> ModCardViewerActions(card, chatVm, vm, onDone = modVm::closeUserCard) },
            cardMessage = { m -> ModCardHistoryText(m, vm.lines, vm.emotes.rooms, badges, decor) },
        )
        CommandQuestionDialog(vm.commandQuestions)
        // Everyone: user card, badge info, rewards (see ui/chat).
        ChannelChatDialogs(chatVm, vm, vm.lines)
        // Tap an emote in chat: its details (see emotes/EmoteInfoSheet.kt).
        app.ultraviolet.emotes.EmoteInfoHost(vm.emotes)
    }
    // Raids, live viewer count, stream ended (Hermes, see ui/live/StreamLiveUi.kt).
    app.ultraviolet.ui.live.ChannelLiveEffects(vm)
}

@Composable
private fun StreamInfo(
    stream: Stream?,
    name: String,
    saved: Boolean,
    avatarUrl: String?,
    onToggleSaved: (() -> Unit)?,
    loading: Boolean = false,
    /** The channel's page (tapping the picture). */
    onProfile: (() -> Unit)? = null,
) {
    Row(
        Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainer).padding(start = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AsyncImage(
            rememberCrossfadeImage(avatarUrl), onProfile?.let { stringResource(R.string.profile_open) },
            Modifier.padding(end = 10.dp).size(34.dp).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceContainerHighest)
                .then(if (onProfile != null) Modifier.clickable(onClick = onProfile) else Modifier),
        )
        Column(Modifier.weight(1f).padding(vertical = 8.dp)) {
            Text(stream?.title?.ifBlank { null } ?: name, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (stream != null) {
                GameAndStats(
                    stream.gameName,
                    listOf(pluralStringResource(R.plurals.overview_viewers, stream.viewerCount, compactCount(stream.viewerCount)), uptime(stream.startedAt)),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else if (loading) {
                // The second line's room while the channel loads, so the block doesn't grow when it arrives.
                Text("", style = MaterialTheme.typography.bodySmall)
            }
        }
        if (onToggleSaved != null) {
            IconButton(onClick = onToggleSaved) {
                Icon(
                    if (saved) Icons.Default.Bookmark else Icons.Default.BookmarkBorder,
                    stringResource(if (saved) R.string.channel_unsave else R.string.channel_save),
                    tint = if (saved) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

/** The most of the screen's height the video takes in portrait (the rest is the stream info and chat). */
private const val VIDEO_MAX_FRACTION = 0.45f
private val LANDSCAPE_CHAT_WIDTH = 340.dp
/** From this window width up (unfolded foldables), portrait puts chat beside the video. */
private val WIDE_MIN_WIDTH = 600.dp
/** ... unless the window is this much higher than wide (a tablet held upright). */
private const val TALL_RATIO = 1.4f
private fun isWide(width: Dp, height: Dp) = width >= WIDE_MIN_WIDTH && height < width * TALL_RATIO
private val WIDE_CHAT_WIDTH = 400.dp
/** The most of the height the video takes in that layout (the stream info goes under it). */
private const val WIDE_VIDEO_MAX_FRACTION = 0.7f
/** The most of the width the landscape chat panel takes. */
private const val LANDSCAPE_CHAT_MAX_FRACTION = 0.42f

/** Between folding the stream info and the event bars with one swipe: this much further. */
private val FOLD_NOTCH = 24.dp

/** Height of the extras row (ui/channelextras), kept while it waits for the channel. */
private val EXTRAS_ROW = 44.dp

/**
 * Stream info, chat banners and the chat list share what is left once the mod bar and the chat box below have their
 * room: being in one weighted column, they are measured after those, so a long pinned message, a poll and a hype
 * train at once, or the keyboard taking half the screen, can never squeeze the chat box away. The banners take at
 * most [BANNERS_MAX_FRACTION] of the space under the stream info and scroll beyond that; the chat list gets the rest.
 */
@Composable
private fun ColumnScope.ChatStack(top: @Composable () -> Unit, banners: @Composable (ScrollState) -> Unit, chat: @Composable BoxScope.() -> Unit) {
    Column(Modifier.weight(1f).fillMaxWidth()) {
        top()
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
            val bannersMax = maxHeight * BANNERS_MAX_FRACTION
            val scroll = rememberScrollState()
            Column(Modifier.fillMaxSize()) {
                Box(Modifier.fillMaxWidth().heightIn(max = bannersMax).verticalScroll(scroll)) { banners(scroll) }
                Box(Modifier.weight(1f).fillMaxWidth(), content = chat)
            }
        }
    }
}

private const val BANNERS_MAX_FRACTION = 0.5f

/**
 * [folded]: slides up out of its room, then takes none and shows nothing (nor takes touches), but stays composed, so
 * its state and what it runs carry on; unfolded it comes back as it was. In step with the keyboard, which moves the
 * chat below at the same time.
 */
@Composable
private fun Modifier.foldedAway(folded: Boolean): Modifier {
    val shown = animateFloatAsState(if (folded) 0f else 1f, Motion.move(), label = "fold")
    return graphicsLayer {
        alpha = shown.value
        clip = shown.value < 1f
    }.layout { measurable, constraints ->
        // Always measured whole: only its place moves, its content isn't laid out again.
        val placeable = measurable.measure(constraints.copy(minHeight = 0))
        val room = (placeable.height * shown.value).roundToInt()
        layout(placeable.width, room) { if (shown.value > 0f) placeable.place(0, room - placeable.height) }
    }
}

/** Guests can read chat but not write: in place of the input box. */
@Composable
internal fun GuestChatNotice() {
    app.ultraviolet.ui.login.GuestLoginRow(
        stringResource(R.string.guest_chat_read_only),
        Modifier.background(MaterialTheme.colorScheme.surfaceContainer).padding(start = 12.dp, end = 4.dp),
    )
}

/** The top of the window in landscape where a downward pull is the system's (status bar, notifications): playerSwipes. */
private val SYSTEM_EDGE = 40.dp
