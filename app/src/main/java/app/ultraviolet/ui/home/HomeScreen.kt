package app.ultraviolet.ui.home

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Login
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Category as CategoryIcon
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Event
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.LiveTv
import androidx.compose.material.icons.filled.People
import androidx.compose.material.icons.filled.Explore
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.graphics.Brush
import kotlinx.coroutines.flow.collectLatest
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.SnackbarDuration
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.util.lerp
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.ultraviolet.R
import app.ultraviolet.background.appOnScreen
import app.ultraviolet.session.SessionState
import app.ultraviolet.twitch.helix.Category
import app.ultraviolet.ui.common.Leaving
import app.ultraviolet.ui.common.Motion
import app.ultraviolet.ui.common.Thumbnails
import app.ultraviolet.ui.common.rememberCrossfadeImage
import app.ultraviolet.ui.follow.FollowActionsViewModel
import app.ultraviolet.ui.follow.FollowDialogs
import app.ultraviolet.ui.follow.rememberUnfollowConfirmation
import app.ultraviolet.ui.mod.ModChannelItem
import app.ultraviolet.ui.mod.ModerationScreen
import app.ultraviolet.ui.mod.ModerationViewModel
import app.ultraviolet.ui.nav.LocalAppActions
import coil3.compose.AsyncImage
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.ceil
import kotlin.math.floor
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.animation.animateContentSize
import app.ultraviolet.ui.common.AppDropdownMenu
import app.ultraviolet.ui.common.AppMenuItem

/**
 * The start screen: Following, Browse, (for moderators of active channels) Mod and Settings as pages, with a
 * floating tab bar of icons (bottom or top, Settings) that hides while scrolling down and comes back on scrolling up.
 * One row at the very top holds the app's name, the page's categories ([HomeSection], e.g. Live / Activity / Offline)
 * and the actions, so the lists get the rest of the screen. Sideways swipes are split by where they start
 * ([SwipeZones]): each half swipes the bar on its side (tab bar at the bottom: the bottom half changes pages).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    guest: Boolean,
    openChannel: (String) -> Unit,
    openWebLogin: () -> Unit,
    openModeration: () -> Unit,
    openModChannel: (ModChannelItem) -> Unit,
    openStreamManager: () -> Unit,
    openCategory: (Category) -> Unit,
    openMultiView: () -> Unit = {},
    /** Shown beside a channel on a wide screen: back belongs to the channel, so the page's own back steps are off. */
    sidePane: Boolean = false,
    vm: HomeViewModel = hiltViewModel(),
    following: FollowingPageViewModel = hiltViewModel(),
    browse: BrowseViewModel = hiltViewModel(),
    follow: FollowActionsViewModel = hiltViewModel(),
) {
    val session by vm.sessionState.collectAsStateWithLifecycle()
    val account = (session as? SessionState.LoggedIn)?.account
    val missingScopes = (session as? SessionState.LoggedIn)?.missingScopes.orEmpty()
    // Twitch called the twitch.tv web login expired: logging in again in the app renews it (single login).
    val webExpired by app.ultraviolet.session.WebLoginHealth.expired.collectAsStateWithLifecycle()
    val barAtTop by vm.navBarAtTop.collectAsStateWithLifecycle()
    val barLabels by vm.navBarLabels.collectAsStateWithLifecycle()
    val modTab by vm.moderationTab.collectAsStateWithLifecycle()
    val zones by vm.swipeZones.collectAsStateWithLifecycle()
    val browseTag by browse.activeTag.collectAsStateWithLifecycle()
    val multi by follow.multi.collectAsStateWithLifecycle()
    val followingState by following.state.collectAsStateWithLifecycle()
    val actions = LocalAppActions.current
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    val autoLurkMenu = rememberAutoLurkMenu()
    val unfollow = rememberUnfollowConfirmation()
    var loggingOut by remember { mutableStateOf(false) }
    if (loggingOut) LogOutDialog(onLogOut = { loggingOut = false; vm.signOut() }, onDismiss = { loggingOut = false })
    var menu by remember { mutableStateOf(false) }
    var showDownloads by remember { mutableStateOf(false) }
    if (showDownloads) app.ultraviolet.ui.downloads.DownloadsDialog(onDismiss = { showDownloads = false })
    var showStats by remember { mutableStateOf(false) }
    if (showStats) app.ultraviolet.ui.stats.WatchStatsDialog(onDismiss = { showStats = false })
    var focusSearch by rememberSaveable { mutableIntStateOf(0) }
    // Browse's search box shows only after the search button (or while it holds text).
    var searchOpen by rememberSaveable { mutableStateOf(false) }
    var barVisible by remember { mutableStateOf(true) }

    val pages = buildList {
        add(HomePage.Following)
        add(HomePage.Browse)
        if (!guest && modTab) add(HomePage.Moderation)
        add(HomePage.Settings)
    }
    val pager = rememberPagerState(pageCount = { pages.size })
    val current = pages.getOrElse(pager.currentPage) { HomePage.Following }
    // Each page's categories, swiped through on their own.
    val followingSections = sectionsOf(HomePage.Following, guest)
    val browseSections = sectionsOf(HomePage.Browse, guest)
    val followingPager = rememberPagerState(pageCount = { followingSections.size })
    val browsePager = rememberPagerState(pageCount = { browseSections.size })
    val modPager = rememberPagerState(pageCount = { 1 })
    val settingsPager = rememberPagerState(pageCount = { 1 }) // its own: two pagers can't share one state
    fun sectionPager(page: HomePage): PagerState = when (page) {
        HomePage.Following -> followingPager
        HomePage.Browse -> browsePager
        HomePage.Moderation -> modPager
        HomePage.Settings -> settingsPager
    }
    fun sectionsFor(page: HomePage): List<HomeSection> = when (page) {
        HomePage.Following -> followingSections
        HomePage.Browse -> browseSections
        HomePage.Moderation, HomePage.Settings -> sectionsOf(page, guest)
    }
    fun select(page: HomePage) {
        barVisible = true
        scope.launch { pager.animateScrollToPage(pages.indexOf(page).coerceAtLeast(0)) }
    }
    fun selectSection(page: HomePage, index: Int) {
        scope.launch { sectionPager(page).animateScrollToPage(index) }
    }
    val modVm: ModerationViewModel? = if (HomePage.Moderation in pages) hiltViewModel() else null
    // A tag tapped on any stream: Browse searches live streams with it (TagSearch.kt).
    fun searchTag(tag: String) {
        browse.searchTag(tag)
        select(HomePage.Browse)
    }
    val requestedTag by TagSearchRequests.pending.collectAsStateWithLifecycle()
    LaunchedEffect(requestedTag) {
        requestedTag?.let {
            searchTag(it)
            TagSearchRequests.consume(it)
        }
    }

    LaunchedEffect(followingState.message) {
        followingState.message?.let {
            snackbar.showSnackbar(it)
            following.messageShown()
        }
    }
    LaunchedEffect(pager.currentPage) { barVisible = true }
    BackHandler(enabled = !sidePane && pager.currentPage != 0) { select(HomePage.Following) }
    // Back first returns to the page's first category.
    BackHandler(enabled = !sidePane && sectionPager(current).currentPage != 0) { selectSection(current, 0) }
    // On Browse, back first leaves a tag search, then closes the search box.
    BackHandler(enabled = !sidePane && current == HomePage.Browse && browseTag == null && searchOpen) { searchOpen = false; browse.search("") }
    BackHandler(enabled = !sidePane && current == HomePage.Browse && browseTag != null) { browse.clearTag() }

    fun refreshCurrent() {
        Thumbnails.refresh()
        when (current) {
            HomePage.Following -> following.refresh(force = true)
            HomePage.Browse -> browse.refresh()
            HomePage.Moderation -> modVm?.refresh()
            HomePage.Settings -> Unit
        }
    }
    // Back on this screen after a while (another screen, another app): new previews, and lists if they're old.
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        Thumbnails.refreshIfOlderThan()
        following.refreshIfOlderThan(LIST_MAX_AGE_MS)
        browse.refreshIfOlderThan(LIST_MAX_AGE_MS)
    }
    // Live lists go stale: reload the visible one every two minutes while the screen is shown.
    LaunchedEffect(current) {
        while (true) {
            delay(LIST_MAX_AGE_MS)
            // Not while the app is in the background (a stream or a lurk keeps it running): coming back reloads above.
            if (!appOnScreen()) continue
            Thumbnails.refreshIfOlderThan()
            when (current) {
                HomePage.Following -> following.refresh()
                HomePage.Browse -> browse.refresh()
                HomePage.Moderation, HomePage.Settings -> Unit
            }
        }
    }

    // Hide the tab bar while scrolling down, show it again on the way up.
    val hideOnScroll = remember {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (available.y < -SCROLL_SLOP) barVisible = false else if (available.y > SCROLL_SLOP) barVisible = true
                return Offset.Zero
            }
        }
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        floatingActionButton = {
            // Not on Settings: there it would sit over the rows' text, and there is nothing to watch.
            Leaving(
                multi.size.takeIf { it > 0 && current != HomePage.Settings },
                // Scales only: a fade would clip the button's shadow to a box while it lasts.
                enter = scaleIn(Motion.enter()), exit = scaleOut(Motion.exit()),
            ) { count ->
                // Tap: open the multi-view. Hold: clear its channels (with Undo), instead of removing each one there.
                // The button has no long press of its own: a press held past the long-press time clears, and the
                // click that its release then sends is skipped.
                val fabInteractions = remember { MutableInteractionSource() }
                var held by remember { mutableStateOf(false) }
                val haptics = LocalHapticFeedback.current
                val longPressMs = LocalViewConfiguration.current.longPressTimeoutMillis
                val cleared = stringResource(R.string.multi_cleared)
                val undo = stringResource(R.string.multi_reset_undo)
                val together = pluralStringResource(R.plurals.multi_watch_together, count, count)
                LaunchedEffect(fabInteractions) {
                    fabInteractions.interactions.collectLatest { interaction ->
                        if (interaction !is PressInteraction.Press) return@collectLatest
                        held = false
                        delay(longPressMs)
                        held = true
                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                        scope.launch {
                            val before = follow.clearMulti()
                            if (snackbar.showSnackbar(cleared, actionLabel = undo, duration = SnackbarDuration.Short) == SnackbarResult.ActionPerformed) {
                                follow.restoreMulti(before)
                            }
                        }
                    }
                }
                val lift by animateDpAsState(if (barAtTop || !barVisible) 0.dp else BAR_SPACE - 16.dp, Motion.move(), label = "together")
                ExtendedFloatingActionButton(
                    onClick = { if (held) held = false else openMultiView() },
                    interactionSource = fabInteractions,
                    // Just its icon while the bars are away: the lists under it have more to show then. The icon has
                    // the name for screen readers, as the button leaves its text out for them.
                    expanded = barVisible,
                    icon = { Icon(Icons.Default.GridView, together) },
                    text = { Text(together) },
                    // Above the tab bar when that is at the bottom; down in the corner while the bar is away.
                    modifier = Modifier.padding(bottom = lift),
                )
            }
        },
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize()) {
            AnimatedVisibility(
                missingScopes.isNotEmpty(),
                enter = fadeIn(Motion.enter()) + expandVertically(Motion.enter()),
                exit = fadeOut(Motion.exit()) + shrinkVertically(Motion.exit()),
            ) {
                Card(
                    onClick = actions.openRelogin,
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                ) {
                    Text(app.ultraviolet.ui.login.reloginBannerText(missingScopes), Modifier.padding(12.dp))
                }
            }
            AnimatedVisibility(
                missingScopes.isEmpty() && webExpired && session is SessionState.LoggedIn,
                enter = fadeIn(Motion.enter()) + expandVertically(Motion.enter()),
                exit = fadeOut(Motion.exit()) + shrinkVertically(Motion.exit()),
            ) {
                Card(
                    onClick = actions.openRelogin,
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                ) {
                    Text(stringResource(R.string.relogin_web_expired_banner), Modifier.padding(12.dp))
                }
            }
            // Sideways swipes: which pager moves depends on where the finger lands (SwipeZones). Both pagers have
            // their own swiping off; this drives them and settles them on a page when the finger lifts.
            var areaHeight by remember { mutableFloatStateOf(0f) }
            var dragged by remember { mutableStateOf<PagerState?>(null) }
            var dragStart by remember { mutableIntStateOf(0) }
            var settle by remember { mutableStateOf<Job?>(null) }
            val flingVelocity = with(LocalDensity.current) { FLING_VELOCITY.toPx() }
            // The header row's and top tabs' real heights (bigger text makes them taller than their usual room):
            // the lists start under them, and the top tabs under the header, on any screen and font size.
            val density = LocalDensity.current
            var headerSpace by remember { mutableStateOf(HEADER_SPACE) }
            var topTabsSpace by remember { mutableStateOf(TOP_TABS_SPACE) }
            val drag = rememberDraggableState { delta -> dragged?.dispatchRawDelta(-delta) }
            Box(
                Modifier.weight(1f).fillMaxWidth()
                    .onSizeChanged { areaHeight = it.height.toFloat() }
                    .draggable(
                        drag,
                        Orientation.Horizontal,
                        onDragStarted = { at ->
                            settle?.cancel()
                            val inner = sectionPager(current)
                            val target = if (inner.pageCount <= 1 || zones.swipesPages(at.y, areaHeight, tabBarAtTop = barAtTop)) pager else inner
                            dragged = target
                            dragStart = target.currentPage
                        },
                        onDragStopped = { velocity ->
                            val target = dragged
                            dragged = null
                            if (target != null) {
                                val page = settlePage(target.currentPage + target.currentPageOffsetFraction, dragStart, velocity, flingVelocity, target.pageCount)
                                settle = scope.launch { target.animateScrollToPage(page) }
                            }
                        },
                    ),
            ) {
                HorizontalPager(
                    state = pager,
                    key = { pages.getOrNull(it)?.name ?: it },
                    userScrollEnabled = false,
                    modifier = Modifier.fillMaxSize().nestedScroll(hideOnScroll),
                ) { index ->
                    val page = pages.getOrNull(index) ?: return@HorizontalPager
                    val sections = sectionsFor(page)
                    val inner = sectionPager(page)
                    // The lists start under the header row (and the tab bar, when that is on top) and scroll under them.
                    val topInset = headerSpace + if (barAtTop) topTabsSpace else 0.dp
                    val bottomInset = if (barAtTop) 16.dp else BAR_SPACE
                    // The last cards scroll clear of the "Watch together" button too.
                    val fabSpace = if (multi.size > 0) FAB_SPACE else 0.dp
                    val contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = topInset, bottom = bottomInset + fabSpace)
                    Column(Modifier.fillMaxSize()) {
                        HorizontalPager(
                            state = inner,
                            key = { sections.getOrNull(it)?.name ?: it },
                            userScrollEnabled = false,
                            modifier = Modifier.weight(1f).fillMaxWidth(),
                        ) { i ->
                            val section = sections.getOrNull(i) ?: return@HorizontalPager
                            when (section) {
                                HomeSection.Live, HomeSection.Activity, HomeSection.Offline -> FollowingPage(
                                    vm = following, follow = follow, guest = guest, section = section, contentPadding = contentPadding,
                                    openChannel = openChannel, onTag = ::searchTag, onUnfollowRequest = { unfollow.channel = it },
                                    onBrowse = { select(HomePage.Browse) },
                                )
                                HomeSection.TopCategories, HomeSection.Recommendations, HomeSection.Networking -> BrowsePage(
                                    vm = browse, follow = follow, section = section,
                                    focusSearch = if (i == 0) focusSearch else 0, contentPadding = contentPadding,
                                    searchOpen = searchOpen, onCloseSearch = { searchOpen = false },
                                    openChannel = openChannel, openCategory = openCategory, onTag = ::searchTag,
                                    onUnfollowRequest = { unfollow.channel = it },
                                )
                                HomeSection.Mod -> if (modVm != null) Box(Modifier.padding(top = topInset)) {
                                    ModerationScreen(onBack = { select(HomePage.Following) }, openChannel = openModChannel, vm = modVm, embedded = true)
                                }
                                // Settings has its own title bar (with back inside its pages), so no header over it.
                                HomeSection.Settings -> Box(Modifier.padding(top = if (barAtTop) topTabsSpace else 0.dp)) {
                                    app.ultraviolet.ui.settings.SettingsScreen(
                                        onBack = { select(HomePage.Following) }, openWebLogin = openWebLogin,
                                        embedded = true, bottomPadding = bottomInset,
                                    )
                                }
                            }
                        }
                    }
                }
                // One row at the very top instead of an app bar: the app's name, the page's categories and the app's
                // actions. It slides away while scrolling down, like the tab bar; Settings has a title bar of its own.
                // The page's colour behind it fades out by where the lists start, so the name reads over a list scrolled under it.
                val sections = sectionsFor(current)
                val inner = sectionPager(current)
                val page = MaterialTheme.colorScheme.background
                val fade = remember(page) { Brush.verticalGradient(0f to page, 0.7f to page.copy(alpha = 0.92f), 1f to page.copy(alpha = 0f)) }
                HidingBar(barVisible && current != HomePage.Settings, top = true, gap = 0.dp, Modifier.align(Alignment.TopCenter).fillMaxWidth()) {
                  BoxWithConstraints(Modifier.fillMaxWidth().background(fade).padding(horizontal = 16.dp, vertical = HEADER_PAD)) {
                    // Narrow screens (or big text) with categories: the categories keep the room, the name goes.
                    val showName = sections.size <= 1 || maxWidth >= NAME_MIN_WIDTH
                    val nameMax = maxWidth * NAME_MAX_FRACTION
                    Row(
                        Modifier.onSizeChanged { headerSpace = maxOf(HEADER_SPACE, with(density) { it.height.toDp() } + HEADER_PAD * 2) },
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        if (showName) {
                            Text(
                                stringResource(R.string.app_name), style = MaterialTheme.typography.titleLarge,
                                maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = nameMax),
                            )
                        }
                        // The pills drop labels to fit the room they get (PillTabBar).
                        Box(Modifier.weight(1f), contentAlignment = if (showName) Alignment.Center else Alignment.CenterStart) {
                            if (sections.size > 1) {
                                PillTabBar(
                                    items = sections.map { it.look() },
                                    selected = inner.currentPage,
                                    onSelect = { selectSection(current, it) },
                                    position = { inner.currentPage + inner.currentPageOffsetFraction },
                                    compact = true,
                                )
                            }
                        }
                        BarSurface {
                            Row(Modifier.padding(COMPACT_BAR_PADDING), horizontalArrangement = Arrangement.spacedBy(TAB_SPACING)) {
                                BarButton(Icons.Default.Search, stringResource(R.string.nav_search)) {
                                    searchOpen = true
                                    select(HomePage.Browse); selectSection(HomePage.Browse, 0); focusSearch++
                                }
                                if (account != null) {
                                    // Your own channel in one tap; holding it opens the menu.
                                    AsyncImage(
                                        rememberCrossfadeImage(account.profileImageUrl),
                                        stringResource(R.string.motion_own_channel),
                                        Modifier.size(COMPACT_ITEM).padding(4.dp).clip(CircleShape)
                                            .combinedClickable(
                                                onClickLabel = stringResource(R.string.motion_own_channel),
                                                onLongClickLabel = stringResource(R.string.menu),
                                                onLongClick = { menu = true },
                                                onClick = { openChannel(account.login) },
                                            ),
                                    )
                                }
                                Box {
                                    BarButton(Icons.Default.MoreVert, stringResource(R.string.menu)) { menu = true }
                                    AppDropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                                        // Everyday things first, a moderator's or streamer's tools after them, logging out last.
                                        if (guest) {
                                            AppMenuItem(
                                                text = { Text(stringResource(R.string.log_in)) },
                                                leadingIcon = { Icon(Icons.AutoMirrored.Filled.Login, null) },
                                                onClick = { menu = false; actions.logIn() },
                                            )
                                            MenuDivider()
                                        }
                                        // Lists also refresh by pulling them down.
                                        AppMenuItem(
                                            text = { Text(stringResource(R.string.nav_refresh)) },
                                            leadingIcon = { Icon(Icons.Default.Refresh, null) },
                                            onClick = { menu = false; refreshCurrent() },
                                        )
                                        AppMenuItem(
                                            text = { Text(stringResource(R.string.multi_title)) },
                                            leadingIcon = { Icon(Icons.Default.GridView, null) },
                                            onClick = { menu = false; openMultiView() },
                                        )
                                        app.ultraviolet.ui.drops.DropsMenuItem { menu = false }
                                        // Background lurk without opening a channel (streak channels first).
                                        if (!guest) AutoLurkMenuItem(autoLurkMenu) { menu = false }
                                        if (!guest) app.ultraviolet.ui.whispers.WhispersMenuItem { menu = false }
                                        app.ultraviolet.ui.downloads.DownloadsMenuItem(close = { menu = false }, onOpen = { showDownloads = true })
                                        app.ultraviolet.ui.stats.WatchStatsMenuItem(close = { menu = false }, onOpen = { showStats = true })
                                        // Moderating and running a channel need an account.
                                        if (!guest) {
                                            MenuDivider()
                                            AppMenuItem(
                                                text = { Text(stringResource(R.string.moderation_title)) },
                                                leadingIcon = { Icon(Icons.Default.Shield, null) },
                                                onClick = { menu = false; openModeration() },
                                            )
                                            AppMenuItem(
                                                text = { Text(stringResource(R.string.stream_manager_title)) },
                                                leadingIcon = { Icon(Icons.Default.Videocam, null) },
                                                onClick = { menu = false; openStreamManager() },
                                            )
                                            MenuDivider()
                                            AppMenuItem(
                                                text = { Text(stringResource(R.string.log_out)) },
                                                leadingIcon = { Icon(Icons.AutoMirrored.Filled.Logout, null) },
                                                onClick = { menu = false; loggingOut = true },
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                  }
                }
                // Settings last. Without names (Settings › Start screen) accessibility services still read them out.
                val tabs: @Composable () -> Unit = {
                    PillTabBar(
                        items = pages.map { it.look() },
                        selected = pages.indexOf(current),
                        onSelect = { select(pages[it]) },
                        position = { pager.currentPage + pager.currentPageOffsetFraction },
                        showLabels = barLabels,
                    )
                }
                // The page tabs on top (Settings › Start screen): just under the header row.
                if (barAtTop) {
                    HidingBar(
                        barVisible, top = true, gap = if (current == HomePage.Settings) HEADER_PAD else headerSpace,
                        Modifier.align(Alignment.TopCenter).padding(top = if (current == HomePage.Settings) HEADER_PAD else headerSpace)
                            // (0 while slid away: keeps the room it had.)
                            .onSizeChanged { if (it.height > 0) topTabsSpace = maxOf(TOP_TABS_SPACE, with(density) { it.height.toDp() }) },
                    ) { tabs() }
                } else {
                    HidingBar(barVisible, top = false, gap = 12.dp, Modifier.align(Alignment.BottomCenter).padding(12.dp)) { tabs() }
                }
            }
        }
    }
    FollowDialogs(follow, unfollow.channel, onConfirmDismiss = { unfollow.channel = null })
}

private val BAR_SPACE = 84.dp
/** Room for the bars' shadow past the screen's edge (HidingBar). */
private val BAR_SHADOW = 12.dp
/** The "Watch together" button above the tab bar, and a little air. */
private val FAB_SPACE = 72.dp
private val HEADER_PAD = 6.dp
/** The header row: the compact pills' height and its padding. */
private val HEADER_SPACE = 60.dp
/** The page tabs when they sit under the header (tab bar on top). */
private val TOP_TABS_SPACE = 60.dp
/** Narrower than this, the header row leaves out the app's name when it shows categories. */
private val NAME_MIN_WIDTH = 370.dp
/** The most of the header row the app's name takes (big text). */
private const val NAME_MAX_FRACTION = 0.4f
/** A swipe this fast (per second) moves on a page however far it got. */
private val FLING_VELOCITY = 400.dp
private const val SCROLL_SLOP = 6f
private const val LIST_MAX_AGE_MS = 120_000L

/** Logging out takes records off the phone and needs a new login: asked first. */
@Composable
private fun LogOutDialog(onLogOut: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.log_out_title)) },
        text = { Text(stringResource(R.string.log_out_text)) },
        confirmButton = { TextButton(onClick = onLogOut) { Text(stringResource(R.string.log_out)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

/** Between the ⋮ menu's groups. */
@Composable
private fun MenuDivider() = HorizontalDivider(Modifier.padding(horizontal = 12.dp, vertical = 4.dp), color = MaterialTheme.colorScheme.outlineVariant)

/**
 * Slides a bar out over its edge of the screen and back, [gap] being its distance from that edge (the system bar there
 * comes on top). All the way, so it doesn't need to fade, which would clip its shadow.
 */
@Composable
private fun HidingBar(visible: Boolean, top: Boolean, gap: Dp, modifier: Modifier, content: @Composable () -> Unit) {
    val bars = WindowInsets.systemBars.asPaddingValues()
    val out = with(LocalDensity.current) { (gap + BAR_SHADOW + if (top) bars.calculateTopPadding() else bars.calculateBottomPadding()).roundToPx() }
    AnimatedVisibility(
        visible = visible,
        enter = slideInVertically(Motion.enter()) { if (top) -(it + out) else it + out },
        exit = slideOutVertically(Motion.move()) { if (top) -(it + out) else it + out },
        modifier = modifier,
    ) { content() }
}

/**
 * A pill with one entry ([items]: icon and label) per page or category. The highlight slides between the entries with
 * the pager ([position]: the page shown, with the fraction of a swipe in progress), so it follows the finger instead
 * of jumping.
 */
@Composable
fun PillTabBar(
    items: List<Pair<ImageVector, Int>>,
    selected: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    position: (() -> Float)? = null,
    /** False: icons only, always (the names are still read out by accessibility services). */
    showLabels: Boolean = true,
    /** Smaller, for the header row. */
    compact: Boolean = false,
) {
    // Where each entry is in the pill, for the highlight to slide between them.
    val bounds = remember(items) { mutableStateMapOf<Int, Pair<Float, Float>>() }
    val highlight = MaterialTheme.colorScheme.primaryContainer
    // Labels never wrap: on narrow screens or with large fonts only the selected tab keeps its label, and if even
    // that doesn't fit, the tabs show icons only (the label is still read out by accessibility services).
    val labelStyle = MaterialTheme.typography.labelLarge
    val measurer = rememberTextMeasurer()
    val labels = items.map { stringResource(it.second) }
    BoxWithConstraints(modifier) {
    val density = LocalDensity.current
    val labelWidths = remember(labels, labelStyle, density) {
        labels.map { with(density) { measurer.measure(it, labelStyle, maxLines = 1, softWrap = false).size.width.toDp() } }
    }
    val mode = if (showLabels) tabLabelMode(maxWidth, labelWidths, compact) else TabLabels.IconsOnly
    BarSurface {
        Row(
            Modifier.padding(if (compact) COMPACT_BAR_PADDING else BAR_PADDING).drawBehind {
                val at = (position?.invoke() ?: selected.toFloat()).coerceIn(0f, (items.size - 1).coerceAtLeast(0).toFloat())
                val from = bounds[floor(at).toInt()] ?: return@drawBehind
                val to = bounds[ceil(at).toInt()] ?: from
                val t = at - floor(at)
                val left = lerp(from.first, to.first, t)
                val width = lerp(from.second, to.second, t)
                drawRoundRect(highlight, Offset(left, 0f), Size(width, size.height), CornerRadius(size.height / 2f))
            },
            horizontalArrangement = Arrangement.spacedBy(TAB_SPACING),
            verticalAlignment = Alignment.CenterVertically, // with big text the one with its name is taller
        ) {
            items.forEachIndexed { index, (icon, _) ->
                val isSelected = index == selected
                val tint by animateColorAsState(
                    if (isSelected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                    Motion.move(Motion.SHORT),
                    label = "tabTint",
                )
                val showLabel = mode == TabLabels.All || (mode == TabLabels.SelectedOnly && isSelected)
                val name = labels[index]
                Row(
                    Modifier.onPlaced { bounds[index] = it.positionInParent().x to it.size.width.toFloat() }
                        .clip(CircleShape)
                        .clickable { onSelect(index) }
                        .animateContentSize(Motion.move(Motion.SHORT))
                        .padding(horizontal = if (compact) COMPACT_TAB_PADDING else TAB_PADDING, vertical = if (compact) 8.dp else 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(icon, if (showLabel) null else name, tint = tint, modifier = Modifier.size(TAB_ICON))
                    if (showLabel) {
                        Text(
                            name, color = tint, style = labelStyle, maxLines = 1, softWrap = false,
                            overflow = TextOverflow.Clip, modifier = Modifier.padding(start = TAB_GAP),
                        )
                    }
                }
            }
        }
    }
    }
}

internal enum class TabLabels { All, SelectedOnly, IconsOnly }

/** The floating pill the tab bar and the header's actions sit on. */
@Composable
private fun BarSurface(content: @Composable () -> Unit) {
    Surface(
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        tonalElevation = 3.dp,
        shadowElevation = 6.dp,
        content = content,
    )
}

/** A round icon button as tall as a tab, so the header's pill matches the tab bar. */
@Composable
private fun BarButton(icon: ImageVector, label: String, onClick: () -> Unit) {
    Box(
        Modifier.size(COMPACT_ITEM).clip(CircleShape).clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, label, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(TAB_ICON + 4.dp))
    }
}

private val TAB_ICON = 20.dp
private val TAB_PADDING = 14.dp
private val TAB_GAP = 6.dp
private val TAB_SPACING = 4.dp
private val BAR_PADDING = 6.dp
private val COMPACT_TAB_PADDING = 10.dp
private val COMPACT_BAR_PADDING = 4.dp
/** A header button's size: as tall as a compact tab (icon and 8 dp above and below). */
private val COMPACT_ITEM = TAB_ICON + 16.dp

/** Which labels fit in [available] on one line; [labelWidths] are the labels' single-line widths. */
internal fun tabLabelMode(available: Dp, labelWidths: List<Dp>, compact: Boolean = false): TabLabels {
    val tab = TAB_ICON + (if (compact) COMPACT_TAB_PADDING else TAB_PADDING) * 2
    val base = (if (compact) COMPACT_BAR_PADDING else BAR_PADDING) * 2 + tab * labelWidths.size + TAB_SPACING * (labelWidths.size - 1).coerceAtLeast(0)
    val all = base + labelWidths.fold(0.dp) { sum, w -> sum + w + TAB_GAP }
    if (all <= available) return TabLabels.All
    val widest = labelWidths.maxOrNull() ?: 0.dp // the selected one changes; reserve room for the widest
    if (base + widest + TAB_GAP <= available) return TabLabels.SelectedOnly
    return TabLabels.IconsOnly
}

private fun HomePage.look(): Pair<ImageVector, Int> = when (this) {
    HomePage.Following -> Icons.Default.Favorite to R.string.tab_following
    HomePage.Browse -> Icons.Default.Explore to R.string.tab_browse
    HomePage.Moderation -> Icons.Default.Shield to R.string.tab_mod
    HomePage.Settings -> Icons.Default.Settings to R.string.settings
}

private fun HomeSection.look(): Pair<ImageVector, Int> = when (this) {
    HomeSection.Live -> Icons.Default.LiveTv to R.string.section_live
    HomeSection.Activity -> Icons.Default.Event to R.string.section_activity
    HomeSection.Offline -> Icons.Default.History to R.string.section_offline
    HomeSection.TopCategories -> Icons.Default.CategoryIcon to R.string.section_top_categories
    HomeSection.Recommendations -> Icons.Default.AutoAwesome to R.string.section_recommendations
    HomeSection.Networking -> Icons.Default.People to R.string.section_networking
    HomeSection.Mod -> Icons.Default.Shield to R.string.section_mod
    HomeSection.Settings -> Icons.Default.Settings to R.string.settings
}

/** "Tagged: X  ✕" above filtered lists. */
@Composable
fun TagFilterBar(tag: String, onClear: () -> Unit, modifier: Modifier = Modifier) {
    Row(
        modifier.clip(CircleShape).background(MaterialTheme.colorScheme.secondaryContainer).clickable(onClick = onClear)
            .padding(start = 12.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            stringResource(R.string.nav_tag_filter, tag),
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSecondaryContainer,
        )
        Icon(Icons.Default.Close, stringResource(R.string.nav_clear), Modifier.padding(8.dp).size(18.dp), tint = MaterialTheme.colorScheme.onSecondaryContainer)
    }
}
