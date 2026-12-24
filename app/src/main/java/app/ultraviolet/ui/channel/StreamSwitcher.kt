package app.ultraviolet.ui.channel

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import app.ultraviolet.R
import app.ultraviolet.channels.ChannelDirectory
import app.ultraviolet.channels.MutedChannels
import app.ultraviolet.channels.SavedChannels
import app.ultraviolet.follows.Follows
import app.ultraviolet.playback.NowPlaying
import app.ultraviolet.session.SessionStore
import app.ultraviolet.twitch.catching
import app.ultraviolet.twitch.orElse
import app.ultraviolet.twitch.helix.HelixClient
import app.ultraviolet.twitch.helix.Stream
import app.ultraviolet.twitch.helix.getStreamsByGames
import app.ultraviolet.ui.common.LabelBadge
import app.ultraviolet.ui.common.Motion
import app.ultraviolet.ui.common.Thumbnails
import app.ultraviolet.ui.common.compactCount
import app.ultraviolet.ui.common.rememberThumbnail
import app.ultraviolet.ui.nav.LocalAppActions
import app.ultraviolet.ui.theme.LiveRed
import coil3.compose.AsyncImage
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

/** The streams to switch to; a list is null while it hasn't been loaded. */
data class SwitcherState(
    /** The channel watched before this one, if it is still live. */
    val previous: Stream? = null,
    /** Followed channels that are live (saved ones as a guest), most viewers first. */
    val channels: List<Stream>? = null,
    /** Others in the category of the stream that plays. */
    val category: List<Stream> = emptyList(),
    val categoryName: String = "",
    val guest: Boolean = false,
    /** Twitch couldn't be asked for [channels]. */
    val failed: Boolean = false,
) {
    companion object {
        /** [state] without [current], the stream that plays, without [muted] channels, and with each stream once. Pure. */
        fun tidy(state: SwitcherState, current: String, muted: Set<String>): SwitcherState {
            fun List<Stream>.others() = filter { !it.userLogin.equals(current, ignoreCase = true) }.distinctBy { it.userId }
            val previous = state.previous?.takeIf { !it.userLogin.equals(current, ignoreCase = true) }
            val channels = state.channels?.let { MutedChannels.visible(it, muted).others().filter { s -> s.userId != previous?.userId } }
            val shown = channels.orEmpty().map { it.userId }.toSet() + setOfNotNull(previous?.userId)
            return state.copy(previous = previous, channels = channels, category = MutedChannels.visible(state.category, muted).others().filter { it.userId !in shown })
        }
    }
}

@HiltViewModel
class StreamSwitcherViewModel @Inject constructor(
    private val follows: Follows,
    private val saved: SavedChannels,
    private val muted: MutedChannels,
    private val directory: ChannelDirectory,
    private val helix: HelixClient,
    private val session: SessionStore,
    private val nowPlaying: NowPlaying,
) : ViewModel() {
    private val _state = MutableStateFlow(SwitcherState())
    val state: StateFlow<SwitcherState> = _state.asStateFlow()
    private var job: Job? = null

    /** Asks who is live, for a switcher opened over [login]'s stream in the category [gameId]; what is shown stays meanwhile. */
    fun load(login: String, gameId: String, gameName: String) {
        job?.cancel()
        job = viewModelScope.launch {
            val guest = session.account == null
            _state.update { it.copy(guest = guest, failed = false) }
            Thumbnails.refreshIfOlderThan()
            val hidden = muted.current()
            fun show(change: (SwitcherState) -> SwitcherState) = _state.update { SwitcherState.tidy(change(it), login, hidden) }
            coroutineScope {
                launch {
                    val before = nowPlaying.previousTo(login)
                    val stream = before?.let { catching { directory.user(it)?.let { user -> directory.stream(user) } }.orElse { null } }
                    show { it.copy(previous = stream) }
                }
                launch {
                    val live = catching {
                        if (guest) directory.liveStreams(saved.current().map { it.id }).sortedByDescending { it.viewerCount } else follows.liveStreams()
                    }.orElse { null }
                    show { if (live == null) it.copy(failed = it.channels == null) else it.copy(channels = live) }
                }
                launch {
                    // (Without an account Twitch isn't asked for a category's streams.)
                    val streams = if (guest || gameId.isBlank()) emptyList()
                    else catching { helix.getStreamsByGames(listOf(gameId), first = CATEGORY_STREAMS).data }.orElse { emptyList() }
                    show { it.copy(category = streams, categoryName = gameName) }
                }
            }
        }
    }

    private companion object {
        const val CATEGORY_STREAMS = 20
    }
}

/** Another stream picked: its screen takes this one's place, so back goes to where the first one was opened. */
@Composable
private fun rememberSwitch(login: String, onClose: () -> Unit): (Stream) -> Unit {
    val actions = LocalAppActions.current
    return { stream ->
        onClose()
        actions.followRaid(stream.userLogin, login)
    }
}

/** Portrait: who is live, in a sheet over the chat; the video goes on above it. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StreamSwitcherSheet(login: String, playing: Stream?, onDismiss: () -> Unit, vm: StreamSwitcherViewModel = hiltViewModel()) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Title(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 4.dp))
        SwitcherList(vm, login, playing, rememberSwitch(login, onDismiss), PaddingValues(start = 8.dp, end = 8.dp, bottom = 24.dp), Modifier.fillMaxWidth())
    }
}

/**
 * Landscape and full screen: who is live, sliding in over the right side of the video. Part of the player, not a window
 * of its own: that would bring the system bars back.
 */
@Composable
fun BoxScope.StreamSwitcherPanel(open: Boolean, login: String, playing: Stream?, onDismiss: () -> Unit, vm: StreamSwitcherViewModel = hiltViewModel()) {
    BackHandler(enabled = open, onBack = onDismiss)
    // A tap beside it closes it, and does nothing else.
    if (open) Box(Modifier.matchParentSize().clickable(remember { MutableInteractionSource() }, indication = null, onClick = onDismiss))
    AnimatedVisibility(
        open,
        modifier = Modifier.align(Alignment.CenterEnd),
        enter = slideInHorizontally(Motion.enter()) { it } + fadeIn(Motion.enter()),
        exit = slideOutHorizontally(Motion.exit()) { it } + fadeOut(Motion.exit()),
    ) {
        Surface(
            // (Taps on the panel itself aren't the player's gestures.)
            Modifier.fillMaxHeight().widthIn(max = PANEL_WIDTH).fillMaxWidth(0.8f).clickable(remember { MutableInteractionSource() }, indication = null) {},
            // (Opaque: the player's buttons lie under it.)
            color = MaterialTheme.colorScheme.surface,
            contentColor = MaterialTheme.colorScheme.onSurface,
        ) {
            Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.displayCutout.only(WindowInsetsSides.End))) {
                Row(Modifier.padding(start = 16.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Title(Modifier.weight(1f))
                    IconButton(onClick = onDismiss) { Icon(Icons.Default.Close, stringResource(R.string.close)) }
                }
                SwitcherList(vm, login, playing, rememberSwitch(login, onDismiss), PaddingValues(start = 8.dp, end = 8.dp, bottom = 12.dp), Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun Title(modifier: Modifier) =
    Text(stringResource(R.string.switcher_title), modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium)

@Composable
private fun SwitcherList(vm: StreamSwitcherViewModel, login: String, playing: Stream?, onPick: (Stream) -> Unit, padding: PaddingValues, modifier: Modifier) {
    val state by vm.state.collectAsStateWithLifecycle()
    LaunchedEffect(login, playing?.gameId) { vm.load(login, playing?.gameId.orEmpty(), playing?.gameName.orEmpty()) }
    LazyColumn(modifier, contentPadding = padding) {
        state.previous?.let { section("before", { stringResource(R.string.switcher_before) }, listOf(it), onPick) }
        val channels = state.channels
        when {
            channels == null && state.failed -> item {
                Note(stringResource(R.string.switcher_failed)) {
                    TextButton(onClick = { vm.load(login, playing?.gameId.orEmpty(), playing?.gameName.orEmpty()) }) { Text(stringResource(R.string.try_again)) }
                }
            }
            channels == null -> item { Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() } }
            channels.isEmpty() -> item { Note(stringResource(if (state.guest) R.string.switcher_none_saved else R.string.switcher_none_followed)) }
            else -> section("own", { stringResource(if (state.guest) R.string.switcher_saved else R.string.switcher_followed) }, channels, onPick)
        }
        if (state.category.isNotEmpty()) section("category", { stringResource(R.string.switcher_category, state.categoryName) }, state.category, onPick)
    }
}

private fun LazyListScope.section(key: String, title: @Composable () -> String, streams: List<Stream>, onPick: (Stream) -> Unit) {
    item(key = key) {
        Text(
            title(),
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.padding(start = 8.dp, top = 10.dp, bottom = 4.dp).semantics { heading() },
        )
    }
    items(streams, key = { "$key:${it.userId}" }) { SwitcherRow(it, onPick) }
}

@Composable
private fun Note(text: String, button: @Composable () -> Unit = {}) {
    Column(Modifier.fillMaxWidth().padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
        button()
    }
}

@Composable
private fun SwitcherRow(stream: Stream, onPick: (Stream) -> Unit) {
    // Pressing the row already starts finding its stream, as on a card (StreamPrefetch).
    val warm = LocalAppActions.current.warmStream
    val press = remember { MutableInteractionSource() }
    LaunchedEffect(press, stream.userLogin) { press.interactions.collect { if (it is PressInteraction.Press) warm(stream.userLogin) } }
    Row(
        Modifier.fillMaxWidth().clip(MaterialTheme.shapes.medium)
            .clickable(press, LocalIndication.current) { onPick(stream) }
            .padding(horizontal = 8.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box {
            AsyncImage(
                model = rememberThumbnail(stream.thumbnail(320, 180)),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.width(100.dp).aspectRatio(16f / 9f).clip(MaterialTheme.shapes.small).background(MaterialTheme.colorScheme.surfaceContainerHighest),
            )
            Box(Modifier.align(Alignment.BottomStart).padding(4.dp)) { LabelBadge(compactCount(stream.viewerCount), LiveRed) }
        }
        Column(Modifier.weight(1f).padding(start = 12.dp)) {
            Text(stream.userName, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (stream.title.isNotBlank()) Text(stream.title, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (stream.gameName.isNotBlank()) {
                Text(stream.gameName, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

private val PANEL_WIDTH = 340.dp
