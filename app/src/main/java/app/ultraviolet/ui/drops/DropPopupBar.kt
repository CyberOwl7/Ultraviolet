package app.ultraviolet.ui.drops

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animate
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Redeem
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewModelScope
import androidx.navigation.toRoute
import app.ultraviolet.R
import app.ultraviolet.channels.ChannelDirectory
import app.ultraviolet.drops.ChannelDrop
import app.ultraviolet.drops.DropNote
import app.ultraviolet.drops.DropPopup
import app.ultraviolet.drops.DropSteps
import app.ultraviolet.drops.Drops
import app.ultraviolet.drops.DropsSettings
import app.ultraviolet.twitch.gql.DropCampaign
import app.ultraviolet.twitch.gql.TimedDrop
import app.ultraviolet.ui.ChannelRoute
import app.ultraviolet.ui.common.Motion
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject
import kotlin.math.abs

@HiltViewModel
class DropPopupViewModel @Inject constructor(
    savedState: SavedStateHandle,
    private val directory: ChannelDirectory,
    val drops: Drops,
) : ViewModel() {
    private val login = savedState.toRoute<ChannelRoute>().login.lowercase()
    private val channelId = MutableStateFlow<String?>(null)
    private val steps = DropSteps()

    val settings: StateFlow<DropsSettings> = drops.prefs.settings.stateIn(viewModelScope, SharingStarted.Eagerly, DropsSettings())

    /**
     * What this channel earns. While its screen is shown (and briefly after), Twitch is asked now and every few
     * minutes; progress events update it in between.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    val drop: StateFlow<ChannelDrop?> = channelId.flatMapLatest { id ->
        if (id == null) emptyFlow() else channelFlow {
            launch {
                while (true) {
                    drops.readSession(id)
                    delay(SESSION_EVERY_MS)
                }
            }
            drops.channelDrop(id).collect { send(it) }
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** What to pop up, as it happens: this channel's progress in steps, and every drop that finishes. */
    val popups: Flow<DropPopup> = merge(drop.mapNotNull { d -> d?.let(steps::next) }, drops.finished)

    init {
        viewModelScope.launch {
            channelId.value = runCatching { directory.user(login)?.id }.getOrNull() ?: return@launch
        }
    }

    private companion object {
        const val SESSION_EVERY_MS = 5 * 60_000L
    }
}

/**
 * Drop progress at the bottom edge of the player: pops up for a moment when a drop moved on by a step or finished
 * (claimed by itself with auto-claim on; else with a Claim button), and goes again. A swipe to either side sends it
 * away, a tap opens the Drops window. It only stays with Drops › Settings › Keep the progress bar on screen; swiped
 * away then, it stays away until the channel earns another drop (steps still pop up).
 */
@Composable
fun DropPopupBar(vm: DropPopupViewModel = hiltViewModel()) {
    val settings by vm.settings.collectAsStateWithLifecycle()
    val drop by vm.drop.collectAsStateWithLifecycle()
    val claiming by vm.drops.claiming.collectAsStateWithLifecycle()
    var popup by remember { mutableStateOf<DropPopup?>(null) }
    /** The drop whose bar was swiped away, for the bar that stays. */
    var swiped by remember { mutableStateOf<String?>(null) }
    val seconds by rememberUpdatedState(settings.popupSeconds)
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(vm, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            try {
                vm.popups.collectLatest {
                    popup = it
                    delay(seconds * 1_000L)
                    popup = null
                }
            } finally {
                popup = null // left meanwhile: it isn't still there on coming back
            }
        }
    }
    val kept = drop?.takeIf { settings.keepBar && it.dropId != swiped }?.let { DropPopup(it) }
    val shown = popup ?: kept
    // While it goes, it keeps showing what it was about.
    val last = remember { arrayOfNulls<DropPopup>(1) }
    if (shown != null) last[0] = shown
    AnimatedVisibility(
        shown != null,
        enter = fadeIn(Motion.enter()) + expandVertically(Motion.enter(), expandFrom = Alignment.Top),
        exit = fadeOut(Motion.exit()) + shrinkVertically(Motion.exit(), shrinkTowards = Alignment.Top),
    ) {
        val p = shown ?: last[0] ?: return@AnimatedVisibility
        key(p.drop.dropId) {
            SwipeAway(onAway = { popup = null; swiped = p.drop.dropId }) {
                DropBar(p, claiming = p.drop.dropId in claiming, onOpen = vm.drops::openWindow, onClaim = vm.drops::claimNow)
            }
        }
    }
}

@Composable
private fun DropBar(
    popup: DropPopup,
    claiming: Boolean,
    onOpen: () -> Unit,
    onClaim: (DropCampaign, TimedDrop) -> Unit,
) {
    val d = popup.drop
    val full = popup.outcome != null || d.claimable
    Surface(onClick = onOpen, color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.Redeem, null, Modifier.size(16.dp), tint = DropColor)
                Spacer(Modifier.width(6.dp))
                Text(
                    d.drop?.name?.ifBlank { null } ?: d.campaign?.name?.ifBlank { null } ?: stringResource(R.string.drops_this_channel),
                    style = MaterialTheme.typography.labelMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    when {
                        popup.outcome == DropNote.Kind.Claimed -> stringResource(R.string.drops_claimed)
                        full -> stringResource(R.string.drops_ready)
                        else -> stringResource(R.string.drops_minutes_short, d.currentMinutes, d.requiredMinutes)
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 6.dp),
                )
                val c = d.campaign
                val dd = d.drop
                when {
                    claiming -> CircularProgressIndicator(Modifier.padding(horizontal = 10.dp).size(16.dp), strokeWidth = 2.dp)
                    // Not one Twitch wants claimed on its own page: the Drops window (a tap) leads there.
                    c != null && dd != null && d.claimable && (popup.outcome == null || popup.outcome == DropNote.Kind.Ready) ->
                        TextButton(onClick = { onClaim(c, dd) }) { Text(stringResource(R.string.drops_claim)) }
                }
            }
            LinearProgressIndicator(
                progress = { if (full) 1f else d.fraction },
                color = DropColor,
                modifier = Modifier.fillMaxWidth().padding(end = 8.dp, top = 2.dp, bottom = 2.dp).height(4.dp).clip(RoundedCornerShape(2.dp)),
            )
        }
    }
}

/** [content] follows a sideways drag; let go far enough (or flung), it slides out and [onAway] is called. */
@Composable
private fun SwipeAway(onAway: () -> Unit, content: @Composable () -> Unit) {
    var offset by remember { mutableFloatStateOf(0f) }
    var width by remember { mutableIntStateOf(1) }
    val fling = with(LocalDensity.current) { FLING_VELOCITY.toPx() }
    Box(
        Modifier.fillMaxWidth()
            .onSizeChanged { width = it.width.coerceAtLeast(1) }
            .draggable(
                rememberDraggableState { delta -> offset += delta },
                Orientation.Horizontal,
                onDragStopped = { velocity ->
                    val at = offset
                    // A fling back toward the middle keeps it.
                    val away = if (abs(velocity) >= fling) velocity * at > 0f else abs(at) >= width * AWAY_FRACTION
                    if (away) {
                        animate(at, if (at > 0f) width.toFloat() else -width.toFloat(), animationSpec = Motion.exit()) { value, _ -> offset = value }
                        onAway()
                    } else {
                        animate(at, 0f, animationSpec = Motion.move()) { value, _ -> offset = value }
                    }
                },
            )
            .graphicsLayer {
                translationX = offset
                alpha = 1f - (abs(offset) / width).coerceIn(0f, 1f)
            },
    ) { content() }
}

/** Dragged this much of its width, the bar goes when let go. */
private const val AWAY_FRACTION = 0.3f
private val FLING_VELOCITY = 400.dp
