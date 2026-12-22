package app.ultraviolet.ui.channel

import android.content.ClipData
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animate
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Reply
import androidx.compose.material.icons.filled.AccountBox
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.ultraviolet.R
import app.ultraviolet.twitch.chat.ChatMessage
import app.ultraviolet.ui.common.MenuEntry
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt
import app.ultraviolet.ui.common.AppDropdownMenu
import app.ultraviolet.ui.common.Motion

/**
 * What a moderator can do from a chat row (see ui/mod/ChannelModTools.kt). Null for everyone else, who keep the
 * plain chat: long-press for Reply and Copy.
 */
class ChatModHooks(
    /** False for the broadcaster, mods and yourself: Twitch refuses actions against them, so no swipe or menu. */
    val canAct: (ChatMessage) -> Boolean,
    val onUser: (ChatMessage) -> Unit,
    val onDelete: (ChatMessage) -> Unit,
    val onTimeout: (ChatMessage) -> Unit,
    val onBan: (ChatMessage) -> Unit,
    val onBotWave: (ChatMessage) -> Unit,
    /** Asks for a reason, then warns the sender. */
    val onWarn: (ChatMessage) -> Unit = {},
    /** Asks for how long, then pins the message to the top of chat. */
    val onPin: (ChatMessage) -> Unit = {},
)

/**
 * The chat, newest at the bottom. Follows new messages while you're at the bottom; scroll up and it stays where you
 * are, with a button to jump back to the latest.
 *
 * Moderators ([mod] set) also get: tap a name for the user card, swipe right to delete, swipe left for a
 * 10-minute timeout, and mod actions in the long-press menu.
 */
@Composable
fun ChatList(
    lines: List<ChatLine>,
    badges: Map<String, String>,
    onReply: (ChatMessage) -> Unit,
    modifier: Modifier = Modifier,
    fontSize: TextUnit = 14.sp,
    mod: ChatModHooks? = null,
    decor: ChatDecor = ChatDecor(),
    /** Shows a "Load earlier messages" row above the oldest line (null: none). */
    earlier: EarlierState? = null,
    onLoadEarlier: () -> Unit = {},
    /**
     * Drawn over the list (floating buttons): gets the empty room below the newest line, in pixels (0 once the
     * lines fill the list), so it can sit where it hides no recent line.
     */
    overlay: (@Composable BoxScope.(roomBelow: () -> Int) -> Unit)? = null,
) {
    // Settings › Chat › Text size, on top of each screen's own size.
    @Suppress("NAME_SHADOWING")
    val fontSize = fontSize * decor.prefs.textScale
    val listState = rememberLazyListState()
    // The "Load earlier messages" row comes before the first line.
    val header = if (earlier != null && lines.isNotEmpty()) 1 else 0
    val headerNow by rememberUpdatedState(header)
    val scope = rememberCoroutineScope()
    var follow by remember { mutableStateOf(true) }

    // The list's own jumps to the newest line aren't the reader scrolling away from it.
    var jumping by remember { mutableStateOf(false) }
    // Each jump runs on its own job: a scroll that interrupts it (the reader's finger, the next jump) cancels the
    // job that scrolled, and that must never be the effect that keeps watching (it stopped for good before, so the
    // keyboard opening hid the newest lines until another message came in).
    val jumpHolder = remember { arrayOfNulls<Job>(1) }
    val latest by rememberUpdatedState(lines)
    /** To the newest line (the last item: after the "Load earlier messages" row, when there is one). */
    fun jumpToNewest() {
        if (latest.isEmpty()) return
        val lastIndex = latest.lastIndex + headerNow
        jumpHolder[0]?.cancel()
        var job: Job? = null
        job = scope.launch {
            try {
                listState.toNewest(lastIndex)
            } catch (_: CancellationException) {
                // interrupted: the next change jumps again
            } finally {
                // Only the latest jump ends "jumping" (a cancelled older one finishing late must not).
                if (jumpHolder[0] === job) jumping = false
            }
        }
        jumpHolder[0] = job
        jumping = true
    }

    LaunchedEffect(listState) {
        snapshotFlow { Triple(listState.isScrollInProgress, listState.canScrollForward, jumping) }.collect { (scrolling, more, auto) ->
            if (scrolling && !auto) follow = !more
        }
    }
    LaunchedEffect(lines.size, follow) {
        if (follow) jumpToNewest()
    }
    // The list shrinking (the keyboard opening, banners coming) keeps its top line where it was, pushing the newest
    // lines out at the bottom: while following, bring them back into sight.
    LaunchedEffect(listState) {
        snapshotFlow { listState.layoutInfo.viewportSize.height }.distinctUntilChanged().collect {
            if (follow) jumpToNewest()
        }
    }
    // And whenever the newest line isn't fully in sight while following (the list settled after the keyboard, a
    // banner, a line growing as its emotes load): checked after each layout, so it can't be missed.
    LaunchedEffect(listState) {
        snapshotFlow { listState.canScrollForward && !listState.isScrollInProgress }.distinctUntilChanged().collect { behind ->
            if (behind && follow && !jumping) jumpToNewest()
        }
    }

    // Older lines put in above while the reader is at the top (by "Load earlier messages"): keep the line they were
    // reading in place, with the newest of the loaded ones just above it, instead of jumping to the oldest loaded.
    val firstKey = lines.firstOrNull()?.key
    val previousFirst = remember { arrayOfNulls<String>(1) }
    LaunchedEffect(firstKey) {
        val before = previousFirst[0]
        previousFirst[0] = firstKey
        if (before == null || headerNow == 0 || follow || listState.firstVisibleItemIndex != 0) return@LaunchedEffect
        val at = latest.indexOfFirst { it.key == before }
        if (at > 0) listState.scrollToItem(at + headerNow - 1)
    }

    Box(modifier) {
        LazyColumn(
            state = listState,
            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
            modifier = Modifier.fillMaxSize(),
        ) {
            if (earlier != null && header == 1) {
                item(key = EARLIER_KEY, contentType = EARLIER_KEY) { EarlierRow(earlier, fontSize, onLoadEarlier) }
            }
            items(lines, key = { it.key }, contentType = { it::class }) { line ->
                when (line) {
                    is ChatLine.Message -> MessageRow(line, badges, fontSize, onReply, mod, decor)
                    is ChatEventLine -> EventRow(line, fontSize, decor)
                    is ChatRedemptionLine -> RedemptionRow(line, fontSize, decor)
                    is ChatLine.System -> SystemRow(line, fontSize)
                }
            }
        }
        // Scales only: a fade would clip the button's shadow to a box while it lasts.
        AnimatedVisibility(!follow, Modifier.align(Alignment.BottomCenter).padding(8.dp), enter = scaleIn(Motion.enter()), exit = scaleOut(Motion.exit())) {
            ExtendedFloatingActionButton(
                onClick = { follow = true; jumpToNewest() },
                icon = { Icon(Icons.Default.ArrowDownward, null) },
                text = { Text(stringResource(R.string.chat_paused)) },
            )
        }
        overlay?.let { draw ->
            // Few lines yet: they start at the top and the room below them is empty; read at layout, not here.
            val roomBelow = remember(listState) {
                {
                    val info = listState.layoutInfo
                    val last = info.visibleItemsInfo.lastOrNull()
                    when {
                        listState.canScrollForward || listState.canScrollBackward -> 0
                        last == null -> info.viewportEndOffset - info.viewportStartOffset
                        else -> (info.viewportEndOffset - (last.offset + last.size)).coerceAtLeast(0)
                    }
                }
            }
            draw(roomBelow)
        }
    }
}

/** The row at the top of chat that loads older messages, or says why it can't. */
@Composable
private fun EarlierRow(state: EarlierState, fontSize: TextUnit, onLoad: () -> Unit) {
    Box(Modifier.fillMaxWidth().padding(vertical = 4.dp), contentAlignment = Alignment.Center) {
        when (state) {
            EarlierState.Loading -> CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
            EarlierState.Done -> Text(
                stringResource(R.string.chat_earlier_none),
                fontSize = fontSize,
                fontStyle = FontStyle.Italic,
                color = MaterialTheme.colorScheme.outline,
            )
            EarlierState.Idle, EarlierState.Failed -> TextButton(onClick = onLoad) {
                Icon(Icons.Default.History, null, Modifier.size(18.dp))
                Text(
                    stringResource(if (state == EarlierState.Failed) R.string.chat_earlier_retry else R.string.chat_earlier_load),
                    Modifier.padding(start = 6.dp),
                )
            }
        }
    }
}

private const val EARLIER_KEY = "earlier"

/** To the newest line, its bottom in sight even when it is taller than the list (a long message, a small list). */
private suspend fun LazyListState.toNewest(lastIndex: Int) {
    scrollToItem(lastIndex)
    if (canScrollForward) scrollBy(TO_END_PX)
}

/** More than any one chat line is tall: [LazyListState.scrollBy] stops at the end. */
private const val TO_END_PX = 100_000f

/** Messages from before the channel was opened are a little dimmer than live ones. */
private const val HISTORICAL_ALPHA = 0.7f

@Composable
private fun MessageRow(
    line: ChatLine.Message,
    badges: Map<String, String>,
    fontSize: TextUnit,
    onReply: (ChatMessage) -> Unit,
    mod: ChatModHooks?,
    decor: ChatDecor,
) {
    val m = line.message
    val dark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val nameColor = remember(m.color, m.userId, dark) { readableNameColor(m.color, m.userId, dark) }
    val muted = MaterialTheme.colorScheme.outline

    var revealed by remember(m.id) { mutableStateOf(false) }
    val (text, inline) = chatLineText(line, badges, fontSize, dark, nameColor, muted, decor, revealed && line.deleted)
    // Badges and name come first in the text; a tap up to the end of the name opens the user card.
    val nameEnd = remember(text, m.displayName) {
        text.text.indexOf(m.displayName + if (m.action) " " else ": ").takeIf { it >= 0 }?.let { it + m.displayName.length } ?: 0
    }
    var layout by remember { mutableStateOf<TextLayoutResult?>(null) }
    var textTop by remember { mutableFloatStateOf(0f) }
    var menu by remember { mutableStateOf(false) }
    val canAct = mod != null && !line.deleted && mod.canAct(m)

    val highlight = ChatHighlight.of(m, line.mentionsMe).background()
    SwipeActions(enabled = canAct, onSwipeRight = { mod?.onDelete(m) }, onSwipeLeft = { mod?.onTimeout(m) }) {
        Column(
            Modifier.fillMaxWidth()
                .pointerInput(m.id, mod != null, decor.onUser, line.deleted, text) {
                    detectTapGestures(
                        onTap = { pos ->
                            val l = layout ?: return@detectTapGestures
                            val inText = pos - Offset(0f, textTop)
                            val offset = l.getOffsetForPosition(inText)
                            val badge = badgeAt(text, l, inText, BADGE_SLOP.toPx())
                            when {
                                badge != null && decor.onBadge != null -> decor.onBadge.invoke(badge, m.originChannelId)
                                offset <= nameEnd -> (mod?.onUser ?: decor.onUser)?.invoke(m)
                                line.deleted -> revealed = !revealed
                            }
                        },
                        onLongPress = { menu = true },
                    )
                }
                .highlightCard(highlight)
                .channelStripe(decor, m.channelId)
                .alpha(if (line.historical) HISTORICAL_ALPHA else 1f)
                .padding(vertical = 2.dp),
        ) {
            ChatterHeader(m, fontSize)
            if (m.rewardId != null) RedemptionHeader(m, line.count, decor, fontSize)
            else powerUpOf(m.messageType)?.let { PowerUpHeader(it, m, decor, fontSize) }
            m.reply?.let { r ->
                Text(
                    "↪ @${r.parentUserLogin}: ${r.parentText}",
                    fontSize = (fontSize.value * 0.85f).sp,
                    color = muted,
                    maxLines = 1,
                )
            }
            ChatLineBody(text, inline, fontSize, onTextLayout = { layout = it }, modifier = Modifier.onPlaced { textTop = it.positionInParent().y })
            if (!line.deleted) decor.messageExtra?.invoke(m)
        }
        MessageMenu(menu, { menu = false }, m, onReply, mod, canAct, decor)
    }
}

/**
 * A highlighted message's [color] behind it, rounded and drawn out into the list's side margins, so its text keeps a
 * distance from the edges and still lines up with the other messages.
 */
private fun Modifier.highlightCard(color: Color): Modifier =
    if (color == Color.Transparent) this else drawBehind {
        val out = 6.dp.toPx()
        drawRoundRect(color, Offset(-out, 0f), Size(size.width + 2 * out, size.height), CornerRadius(6.dp.toPx()))
    }

@Composable
private fun MessageMenu(
    expanded: Boolean,
    onDismiss: () -> Unit,
    m: ChatMessage,
    onReply: (ChatMessage) -> Unit,
    mod: ChatModHooks?,
    canAct: Boolean,
    decor: ChatDecor = ChatDecor(),
) {
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    AppDropdownMenu(expanded = expanded, onDismissRequest = onDismiss) {
        MessageMenuExtras(m, onDismiss, decor, showUserCard = mod == null)
        // Only where one can write: not for guests, nor in a past video's chat.
        if (decor.onMention != null) MenuEntry(R.string.chat_reply, Icons.AutoMirrored.Filled.Reply) { onDismiss(); onReply(m) }
        MenuEntry(R.string.chat_copy, Icons.Default.ContentCopy) {
            onDismiss()
            scope.launch { clipboard.setClipEntry(ClipEntry(ClipData.newPlainText(m.displayName, m.text))) }
        }
        if (mod == null) return@AppDropdownMenu
        HorizontalDivider()
        MenuEntry(R.string.mod_user_card, Icons.Default.AccountBox) { onDismiss(); mod.onUser(m) }
        MenuEntry(R.string.mod_pin_ellipsis, Icons.Default.PushPin) { onDismiss(); mod.onPin(m) }
        if (!canAct) return@AppDropdownMenu
        MenuEntry(R.string.mod_warn_ellipsis, Icons.Default.Warning) { onDismiss(); mod.onWarn(m) }
        MenuEntry(R.string.mod_delete_message, Icons.Default.Delete) { onDismiss(); mod.onDelete(m) }
        MenuEntry(R.string.mod_timeout_10m, Icons.Default.Timer) { onDismiss(); mod.onTimeout(m) }
        MenuEntry(R.string.mod_ban_ellipsis, Icons.Default.Block) { onDismiss(); mod.onBan(m) }
        MenuEntry(R.string.mod_wave_menu, Icons.Default.Groups) { onDismiss(); mod.onBotWave(m) }
    }
}

/**
 * Horizontal swipe on a chat row: past [THRESHOLD] of the width it fires (with a haptic tick when crossing), then
 * the row springs back; the message stays and shows as deleted once Twitch confirms.
 */
@Composable
private fun SwipeActions(enabled: Boolean, onSwipeRight: () -> Unit, onSwipeLeft: () -> Unit, content: @Composable () -> Unit) {
    if (!enabled) {
        Box { content() }
        return
    }
    var offset by remember { mutableFloatStateOf(0f) }
    var width by remember { mutableIntStateOf(1) }
    val haptics = LocalHapticFeedback.current
    val limit = width * THRESHOLD
    val state = rememberDraggableState { delta ->
        val before = abs(offset) >= limit
        offset = (offset + delta).coerceIn(-width.toFloat(), width.toFloat())
        if (before != abs(offset) >= limit) haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
    }
    Box(
        Modifier.fillMaxWidth()
            .onSizeChanged { width = it.width.coerceAtLeast(1) }
            .draggable(
                state = state,
                orientation = Orientation.Horizontal,
                onDragStopped = {
                    when {
                        offset >= limit -> onSwipeRight()
                        offset <= -limit -> onSwipeLeft()
                    }
                    animate(offset, 0f) { value, _ -> offset = value }
                },
            ),
    ) {
        if (offset != 0f) {
            val right = offset > 0
            val armed = abs(offset) >= limit
            Row(
                Modifier.matchParentSize()
                    .background(
                        when {
                            !armed -> MaterialTheme.colorScheme.surfaceVariant
                            right -> MaterialTheme.colorScheme.errorContainer
                            else -> MaterialTheme.colorScheme.tertiaryContainer
                        },
                    )
                    .padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = if (right) Arrangement.Start else Arrangement.End,
            ) {
                if (right) {
                    Icon(Icons.Default.Delete, null)
                    Text(stringResource(R.string.mod_delete_message), Modifier.padding(start = 6.dp))
                } else {
                    Text(stringResource(R.string.mod_timeout_10m), Modifier.padding(end = 6.dp))
                    Icon(Icons.Default.Timer, null)
                }
            }
        }
        Box(
            Modifier.offset { IntOffset(offset.roundToInt(), 0) }
                .background(if (offset != 0f) MaterialTheme.colorScheme.surface else Color.Transparent),
        ) { content() }
    }
}

private const val THRESHOLD = 0.35f

/** How far outside a badge's box a tap still counts as on it (fingers; the nearest badge wins). */
private val BADGE_SLOP = 4.dp

/**
 * The badge drawn at [p] (in [l]'s coordinates), by each badge's own box: the badge's line, from the left edge of
 * its placeholder to the right. Not getOffsetForPosition: that gives the nearest caret position, so a tap on a
 * badge's right half read as the space after it, in the name, and opened the user card instead. [slop] widens each
 * box a little; where two overlap, the nearer badge wins.
 */
private fun badgeAt(text: AnnotatedString, l: TextLayoutResult, p: Offset, slop: Float): String? {
    var best: String? = null
    var bestDistance = Float.MAX_VALUE
    for (a in text.getStringAnnotations(BADGE_TAG, 0, text.length)) {
        if (a.start >= l.layoutInput.text.length || a.end > l.layoutInput.text.length) continue
        val line = l.getLineForOffset(a.start)
        if (p.y < l.getLineTop(line) - slop || p.y > l.getLineBottom(line) + slop) continue
        val start = l.getHorizontalPosition(a.start, usePrimaryDirection = true)
        // A line break right after the badge: its box ends where the line does.
        val end = if (l.getLineForOffset(a.end) == line) l.getHorizontalPosition(a.end, usePrimaryDirection = true) else l.getLineRight(line)
        val distance = when {
            p.x < minOf(start, end) -> minOf(start, end) - p.x
            p.x > maxOf(start, end) -> p.x - maxOf(start, end)
            else -> 0f
        }
        if (distance <= slop && distance < bestDistance) {
            best = a.item
            bestDistance = distance
        }
    }
    return best
}

/** A note from the app in chat, with its button (such as "Log in again") when it offers one. */
@Composable
private fun SystemRow(line: ChatLine.System, fontSize: TextUnit) {
    val actions = app.ultraviolet.ui.nav.LocalAppActions.current
    Column(Modifier.padding(vertical = 2.dp)) {
        Text(
            line.text,
            fontSize = fontSize,
            fontStyle = FontStyle.Italic,
            color = if (line.important) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
        )
        when (line.action) {
            app.ultraviolet.playback.NoteAction.Relogin ->
                androidx.compose.material3.TextButton(onClick = actions.openRelogin) {
                    Text(stringResource(R.string.relogin_note_action))
                }
            null -> Unit
        }
    }
}
