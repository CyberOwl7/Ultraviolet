package app.ultraviolet.presence

import app.ultraviolet.ui.common.fillParent
import android.view.View
import android.webkit.WebView
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.zIndex
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.media3.common.Player
import androidx.navigation.NavDestination
import androidx.navigation.NavDestination.Companion.hasRoute
import app.ultraviolet.R
import app.ultraviolet.ui.ChannelRoute
import app.ultraviolet.ui.WebLoginRoute
import app.ultraviolet.ui.channelpage.ChannelPageRoute
import app.ultraviolet.ui.login.ReloginRoute
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject
import app.ultraviolet.ui.common.AppMenuItem

@HiltViewModel
class PresenceViewModel @Inject constructor(val controller: PresenceController, private val prefs: PresencePrefs) : ViewModel() {
    val settings = prefs.settings.stateIn(viewModelScope, SharingStarted.Eagerly, PresenceSettings())

    fun setPicked(login: String, on: Boolean) {
        viewModelScope.launch { prefs.setPicked(login, on) }
    }
}

/** The web view's own layout size while small: a phone-sized page, scaled down into the tile. */
private val PAGE_WIDTH = 320.dp
private val PAGE_HEIGHT = 180.dp
private val TILE_WIDTH = 112.dp
/** Low enough to see nothing, above 0 so Android still draws it. */
private const val HIDDEN_ALPHA = 0.02f

/**
 * The "Twitch presence" companion, over the whole app (one line in AppNav, the last child of its Box). While it runs,
 * Twitch's page (just its video, muted) sits in a small tile drawn *behind* the app's screens: never seen, but laid
 * out and drawn (nearly transparent, through an offscreen layer), since Android pauses web views that are gone or
 * invisible. It takes no touches and is hidden from
 * accessibility. A channel's ⋮ menu opens it as a panel over the app with the whole page, a stop button and what it
 * costs. Notes over the app: when the page failed (retry), when the time limit stopped it or the page crashed.
 *
 * [player] tells whether the app's stream plays; [destination] is the current screen (another twitch.tv web view
 * there matters when the cookie store is shared).
 */
@Composable
fun PresenceLayer(player: Player?, destination: NavDestination?, inPip: Boolean, vm: PresenceViewModel = hiltViewModel()) {
    val controller = vm.controller
    val otherWebPage = destination != null &&
        (destination.hasRoute<ChannelPageRoute>() || destination.hasRoute<WebLoginRoute>() || destination.hasRoute<ReloginRoute>())
    val onChannel = destination?.hasRoute<ChannelRoute>() == true
    DisposableEffect(controller) {
        controller.setShown(true)
        onDispose { controller.setShown(false) }
    }
    LaunchedEffect(otherWebPage) { controller.setOtherWebPage(otherWebPage) }
    // A listener, not Compose state: it keeps telling while the app's UI is in the background.
    DisposableEffect(player) {
        if (player == null) {
            controller.setPlaying(false)
            return@DisposableEffect onDispose {}
        }
        controller.setPlaying(player.isPlaying)
        val listener = object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) = controller.setPlaying(isPlaying)
        }
        player.addListener(listener)
        onDispose { player.removeListener(listener) }
    }

    val state by controller.state.collectAsState()
    val decision = state.decision
    val expanded by controller.panelOpen.collectAsState()
    val running = decision is PresenceDecision.Run && !state.crashed
    LaunchedEffect(running) { if (!running) controller.setPanelOpen(false) }
    val open = expanded && running && !inPip
    BackHandler(enabled = open) { controller.setPanelOpen(false) }
    var dismissedNote by remember { mutableStateOf<String?>(null) }

    // Below the app's screens (AppNav's NavHost) while hidden, over them as the panel: the same web view either way.
    Box(Modifier.fillMaxSize().zIndex(if (open) 0f else -1f)) {
        if (open) {
            Box(
                Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.45f))
                    .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {
                        controller.setPanelOpen(false)
                    },
            )
        }
        if (running) {
            Box(if (open) Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing) else Modifier.fillMaxSize()) {
                PresenceHost(
                    state = state,
                    run = decision,
                    open = open,
                    controller = controller,
                    onCollapse = { controller.setPanelOpen(false) },
                    modifier = if (open) {
                        Modifier.align(Alignment.BottomCenter).fillMaxWidth().fillMaxHeight(0.78f)
                    } else {
                        Modifier.align(Alignment.Center).size(TILE_WIDTH, TILE_WIDTH * 9f / 16f)
                    },
                )
            }
        }
    }
    if (!inPip && !open) {
        val note = noteFor(state)
        if (note != null && dismissedNote != note.key) {
            Box(
                Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)
                    .padding(start = 8.dp, end = 8.dp, top = 8.dp, bottom = if (onChannel) 64.dp else 84.dp),
            ) {
                PresenceNote(
                    text = note.text,
                    action = note.action,
                    onAction = { if (note.restart) controller.restart() else controller.retry() },
                    onDismiss = { dismissedNote = note.key },
                    modifier = Modifier.align(if (onChannel) Alignment.BottomEnd else Alignment.BottomStart),
                )
            }
        }
    }
}

private class Note(val key: String, val text: String, val action: String, val restart: Boolean)

@Composable
private fun noteFor(state: PresenceState): Note? {
    val d = state.decision
    return when {
        d is PresenceDecision.Idle && d.reason == IdleReason.TimeUp -> Note(
            "time:${d.login}:${state.limitMs}",
            stringResource(R.string.presence_time_up, (state.runMs / 60_000).toInt()),
            stringResource(R.string.presence_keep_going),
            restart = true,
        )
        d is PresenceDecision.Run && state.crashed -> Note(
            "crash:${d.run}",
            stringResource(R.string.presence_status_failed, state.failure.orEmpty()),
            stringResource(R.string.presence_retry),
            restart = false,
        )
        // The page itself can't be seen: what used to show on the tile.
        d is PresenceDecision.Run && (state.page == PageStatus.Failed || state.page == PageStatus.NoVideo) -> Note(
            "page:${d.run}:${state.page}:${state.failure}",
            statusText(state),
            stringResource(R.string.presence_retry),
            restart = false,
        )
        else -> null
    }
}

/** The hidden tile, or (open) the panel: the same web view either way, only its size changes. */
@Composable
private fun PresenceHost(
    state: PresenceState,
    run: PresenceDecision.Run,
    open: Boolean,
    controller: PresenceController,
    onCollapse: () -> Unit,
    modifier: Modifier,
) {
    val status = statusText(state)
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(if (open) 20.dp else 0.dp),
        color = if (open) MaterialTheme.colorScheme.surfaceContainerHigh else Color.Black,
        shadowElevation = if (open) 8.dp else 0.dp,
    ) {
        Column {
            if (open) PanelHeader(state, run.login, status, onCollapse, onStop = controller::stop)
            Box(Modifier.weight(1f).fillMaxWidth().clipToBounds().background(Color.Black)) {
                key(run.run) { PresenceWebView(run, compact = !open, controller = controller) }
                // Hidden: touches that reach it through gaps in the app's screens stop here, not in the page.
                if (!open) Box(Modifier.fillMaxSize().pointerInput(Unit) { awaitPointerEventScope { while (true) awaitPointerEvent() } })
            }
            if (open) PanelFooter(state, onRetry = controller::retry)
        }
    }
}

@Composable
private fun PresenceWebView(run: PresenceDecision.Run, compact: Boolean, controller: PresenceController) {
    val scope = rememberCoroutineScope()
    var webView by remember { mutableStateOf<WebView?>(null) }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val width = if (compact) PAGE_WIDTH else maxWidth
        val height = if (compact) PAGE_HEIGHT else maxHeight
        val scale = if (compact) maxWidth / PAGE_WIDTH else 1f
        AndroidView(
            factory = { context -> controller.newView(context, run, scope).fillParent().also { webView = it } },
            // Small, it's behind the app: nothing in it for TalkBack.
            update = {
                it.importantForAccessibility =
                    if (compact) View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS else View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
            },
            onRelease = { controller.release(it) },
            modifier = Modifier
                .wrapContentSize(Alignment.TopStart, unbounded = true)
                .requiredSize(width, height)
                .graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                    transformOrigin = TransformOrigin(0f, 0f)
                    // Hidden, it must never show, yet keep being drawn (a web view that isn't drawn gets paused):
                    // drawn through an offscreen layer (so its video can't become a hardware overlay above the app)
                    // at an alpha no one can see.
                    if (compact) {
                        alpha = HIDDEN_ALPHA
                        compositingStrategy = androidx.compose.ui.graphics.CompositingStrategy.Offscreen
                    }
                },
        )
    }
    LaunchedEffect(webView, compact) { webView?.let { PresencePage.setCompact(it, compact) } }
}

@Composable
private fun PanelHeader(state: PresenceState, login: String, status: String, onCollapse: () -> Unit, onStop: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, top = 8.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(
                stringResource(R.string.presence_sheet_title, login),
                style = MaterialTheme.typography.titleSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(status, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            val minutes = (state.runMs / 60_000).toInt()
            val mb = PresenceBudget.megabytes(state.runMs)
            Text(
                if (state.limitMs > 0) {
                    stringResource(R.string.presence_sheet_time, minutes, (state.limitMs / 60_000).toInt(), mb)
                } else {
                    stringResource(R.string.presence_sheet_time_unlimited, minutes, mb)
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        TextButton(onClick = onStop) {
            Icon(Icons.Default.Stop, null, Modifier.size(18.dp))
            Text(stringResource(R.string.presence_stop), Modifier.padding(start = 4.dp))
        }
        IconButton(onClick = onCollapse) { Icon(Icons.Default.KeyboardArrowDown, stringResource(R.string.presence_collapse)) }
    }
}

@Composable
private fun PanelFooter(state: PresenceState, onRetry: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(
            stringResource(R.string.presence_sheet_note),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
        )
        if (state.page == PageStatus.Failed || state.page == PageStatus.NoVideo) {
            TextButton(onClick = onRetry) { Text(stringResource(R.string.presence_retry)) }
        }
    }
}

/** A small pill where the tile was: what happened, one action, dismiss. */
@Composable
private fun PresenceNote(text: String, action: String, onAction: () -> Unit, onDismiss: () -> Unit, modifier: Modifier) {
    Surface(modifier, shape = RoundedCornerShape(18.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh, shadowElevation = 6.dp) {
        Row(Modifier.padding(start = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Default.Visibility, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.primary)
            Text(text, style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(start = 6.dp).weight(1f, fill = false))
            TextButton(onClick = onAction) { Text(action) }
            IconButton(onClick = onDismiss, modifier = Modifier.size(36.dp)) {
                Icon(Icons.Default.Close, stringResource(R.string.presence_dismiss), Modifier.size(18.dp))
            }
        }
    }
}

@Composable
private fun statusText(state: PresenceState): String = when (state.page) {
    PageStatus.Loading -> stringResource(R.string.presence_status_loading)
    PageStatus.Playing -> stringResource(R.string.presence_status_playing)
    PageStatus.NoVideo -> stringResource(R.string.presence_status_no_video)
    PageStatus.Failed -> stringResource(R.string.presence_status_failed, state.failure.orEmpty())
}

/**
 * For a channel's ⋮ menu: open the companion's panel while it runs (its page is hidden behind the app otherwise),
 * and pick this channel for it (only shown when it's on for picked channels). [onDone] closes the menu.
 */
@Composable
fun PresenceMenuItem(login: String, onDone: () -> Unit, vm: PresenceViewModel = hiltViewModel()) {
    val settings by vm.settings.collectAsStateWithLifecycle()
    val state by vm.controller.state.collectAsStateWithLifecycle()
    if (state.decision is PresenceDecision.Run && !state.crashed) {
        AppMenuItem(
            text = { Text(stringResource(R.string.presence_open_panel)) },
            leadingIcon = { Icon(Icons.Default.Visibility, null) },
            onClick = {
                onDone()
                vm.controller.setPanelOpen(true)
            },
        )
    }
    if (!settings.enabled || settings.channels != PresenceChannels.Picked) return
    val picked = login.lowercase() in settings.picked
    AppMenuItem(
        text = { Text(stringResource(R.string.presence_menu_item)) },
        leadingIcon = { Icon(Icons.Default.Visibility, null) },
        trailingIcon = { if (picked) Icon(Icons.Default.Check, null) },
        onClick = {
            onDone()
            vm.setPicked(login, !picked)
        },
    )
}
