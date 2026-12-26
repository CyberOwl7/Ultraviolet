package app.ultraviolet.ui.channel

import androidx.compose.runtime.rememberUpdatedState
import kotlin.math.roundToInt
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import app.ultraviolet.R
import app.ultraviolet.twitch.helix.Stream
import app.ultraviolet.ui.common.Motion
import app.ultraviolet.ui.common.compactCount
import app.ultraviolet.ui.common.rememberCrossfadeImage
import app.ultraviolet.ui.common.uptime
import coil3.compose.AsyncImage

/**
 * A part between the player and the chat ([content]: the stream info with title, extras row and info boxes; the event bars),
 * folded away by a swipe up (chat gets the room) and back by a swipe down, following the finger. Folded, a thin [peek]
 * strip stays (with a grabber) so it can be found, tapped or pulled down again.
 */
@Composable
fun Foldable(
    state: FoldState,
    /** What a swipe on it moves: this one first. */
    drag: FoldDrag,
    peek: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    /** Off: swipes on it belong to what is around it (a list that scrolls). */
    swipes: Boolean = true,
    /** How much of the peek there is (0..1). */
    peekShown: () -> Float = { 1f },
    content: @Composable () -> Unit,
) {
    val fling = with(LocalDensity.current) { InfoSwipe.FLING_DP_PER_S.dp.toPx() }
    val latest by rememberUpdatedState(drag)
    val dragged = rememberDraggableState { latest.dragBy(it) }
    Layout(
        contents = listOf(content, peek),
        modifier = modifier
            .clipToBounds()
            .draggable(
                dragged, Orientation.Vertical, enabled = swipes,
                onDragStarted = { latest.start() },
                onDragStopped = { velocity -> latest.settle(velocity, fling) },
            ),
    ) { (contentParts, peekParts), constraints ->
        val loose = Constraints(minWidth = constraints.minWidth, maxWidth = constraints.maxWidth)
        val shown = contentParts.map { it.measure(loose) }
        val folded = peekParts.map { it.measure(loose) }
        val full = shown.maxOfOrNull { it.height } ?: 0
        // Nothing in it now: no peek either.
        val peekHeight = if (full == 0) 0 else ((folded.maxOfOrNull { it.height } ?: 0) * peekShown()).roundToInt()
        state.range = (full - peekHeight).toFloat()
        // Read here (layout and placement), so following the finger re-lays out without recomposing.
        val f = state.fraction
        val height = lerp(peekHeight, full.coerceAtLeast(peekHeight), f).coerceIn(constraints.minHeight, constraints.maxHeight)
        val width = if (constraints.hasBoundedWidth) constraints.maxWidth else (shown + folded).maxOfOrNull { it.width } ?: 0
        layout(width, height) {
            // Unplaced parts take no touches and aren't read out: only what can be seen is there.
            if (f > 0f) shown.forEach { it.placeWithLayer(0, height - full) { alpha = f } }
            if (f < 1f && peekHeight > 0) folded.forEach { it.placeWithLayer(0, 0) { alpha = 1f - f } }
        }
    }
}

/** The folded event bars: a thin strip with a grabber; a tap unfolds them. */
@Composable
fun EventBarsPeek(onExpand: () -> Unit) {
    val label = stringResource(R.string.events_unfold)
    Box(
        Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainer)
            .clickable(onClick = onExpand).semantics { contentDescription = label }.padding(vertical = 7.dp),
        contentAlignment = Alignment.Center,
    ) { Grabber() }
}

@Composable
private fun Grabber(modifier: Modifier = Modifier) = Box(
    modifier.width(32.dp).height(3.dp).clip(CircleShape).background(MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f)),
)

/** The folded info: the title on one line with a grabber; a tap unfolds it. */
@Composable
fun StreamInfoPeek(title: String, onExpand: () -> Unit) {
    val label = stringResource(R.string.motion_info_show)
    Column(
        Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainer)
            .clickable(onClick = onExpand).semantics { contentDescription = label }
            .padding(start = 12.dp, end = 8.dp, top = 4.dp, bottom = 2.dp),
    ) {
        Grabber(Modifier.align(Alignment.CenterHorizontally))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                title,
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Icon(Icons.Default.ExpandMore, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/**
 * Landscape: the stream info over the top of the video (title, category, viewers, uptime, then [extras]: tags,
 * follow, go-live bell and the channel menu) on a soft scrim,
 * shown and hidden with the player controls (fading as they do), below their top row. [insets]: the camera cutout
 * sides to keep clear of.
 */
@Composable
fun BoxScope.StreamInfoOverlay(
    stream: Stream?,
    title: String,
    avatarUrl: String?,
    controlsVisible: Boolean,
    insets: WindowInsets,
    extras: @Composable () -> Unit,
) {
    // Fades with the controls (same timing as their fade in PlayerBox).
    val withControls by animateFloatAsState(
        if (controlsVisible) 1f else 0f,
        if (controlsVisible) Motion.enter(Motion.SHORT) else Motion.exit(Motion.MEDIUM),
        label = "infoWithControls",
    )
    Column(
        Modifier.align(Alignment.TopStart).fillMaxWidth()
            .layout { measurable, constraints ->
                val p = measurable.measure(constraints)
                layout(p.width, p.height) {
                    val f = withControls
                    // Hidden: not placed, so its tags take no taps meant for the video.
                    if (f > 0f) p.placeWithLayer(0, 0) { alpha = f }
                }
            }
            // One scrim from the very top, behind the controls' top row too (PlayerBox leaves out its own top scrim
            // while this shows): a second scrim starting under the row stacked on the first and left a hard edge.
            // Scrim and info only fade with the rest of the controls, without moving.
            .background(OVERLAY_SCRIM)
            .padding(top = CONTROLS_ROW)
            .windowInsetsPadding(insets)
            .padding(start = 16.dp, end = 4.dp, top = 10.dp, bottom = 20.dp), // its menu under the player's gear
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(Modifier.padding(end = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            AsyncImage(
                rememberCrossfadeImage(avatarUrl), null,
                Modifier.padding(end = 10.dp).size(30.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.15f)),
            )
            Column(Modifier.weight(1f)) {
                Text(
                    stream?.title?.ifBlank { null } ?: title,
                    color = Color.White,
                    style = MaterialTheme.typography.titleSmall.copy(shadow = TEXT_SHADOW),
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (stream != null) {
                    GameAndStats(
                        stream.gameName,
                        listOf(compactCount(stream.viewerCount), uptime(stream.startedAt)),
                        style = MaterialTheme.typography.bodySmall.copy(shadow = TEXT_SHADOW),
                        color = Color.White.copy(alpha = 0.92f),
                    )
                }
            }
        }
        // Lined up under the title (past the avatar).
        Box(Modifier.padding(start = 40.dp)) { extras() }
    }
}

/** Height of the player controls' top row (back, title, buttons): the info sits below it. */
private val CONTROLS_ROW = 48.dp
/** Starts as dark as PlayerBox's top scrim (behind the controls' top row), eases off behind the info, then fades out. */
private val OVERLAY_SCRIM = Brush.verticalGradient(
    0f to Color.Black.copy(alpha = 0.7f),
    0.55f to Color.Black.copy(alpha = 0.5f),
    1f to Color.Transparent,
)
/** Keeps the white text readable over bright video. */
private val TEXT_SHADOW = Shadow(Color.Black.copy(alpha = 0.75f), Offset(0f, 1f), blurRadius = 4f)
